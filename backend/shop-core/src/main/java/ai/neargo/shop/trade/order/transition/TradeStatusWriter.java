package ai.neargo.shop.trade.order.transition;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.BaseEntity;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.spi.trade.OrderLogAction;
import ai.neargo.shop.spi.trade.StatusNote;
import ai.neargo.shop.trade.order.machine.aftersale.AfterSaleContext;
import ai.neargo.shop.trade.order.machine.aftersale.AfterSaleEvent;
import ai.neargo.shop.trade.order.machine.aftersale.AfterSaleMachine;
import ai.neargo.shop.trade.order.machine.aftersale.AfterSaleStatus;
import ai.neargo.shop.trade.entity.OrdAfterSale;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.order.StoreOrderValues;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.service.ship.OrderDispatch;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.mapper.OrderStatusLogMapper;
import ai.neargo.shop.trade.order.mapper.PaymentMapper;
import ai.neargo.shop.trade.order.points.OrderPointsClosureFlowService;
import ai.neargo.shop.trade.support.IndustryFulfillmentCodes;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import ai.neargo.shop.trade.order.machine.order.OrderContext;
import ai.neargo.shop.trade.order.machine.order.OrderEvent;
import ai.neargo.shop.trade.order.machine.order.OrderMachine;
import ai.neargo.shop.trade.order.machine.order.OrderStatus;
import ai.neargo.shop.trade.order.machine.payment.PaymentContext;
import ai.neargo.shop.trade.order.machine.payment.PaymentEvent;
import ai.neargo.shop.trade.order.machine.payment.PaymentMachine;
import ai.neargo.shop.trade.order.machine.payment.PaymentStatus;
import ai.neargo.shop.trade.order.mapper.StatusCasMapper;
import ai.neargo.shop.trade.order.statemachine.Actor;
import ai.neargo.shop.trade.order.statemachine.Fired;
import ai.neargo.shop.trade.order.transition.impl.MybatisStatusStore;
import ai.neargo.shop.trade.order.transition.impl.StatusLogStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.beans.BeanUtils;

import java.util.List;
import java.util.Set;
import ai.neargo.shop.trade.order.projection.StoreOrderProjection;

/**
 * 业务服务用的状态写入口（TDD-订单状态机 §2B）：按实体执行一次迁移，经转换门 CAS 落库 + 记流水。
 *
 * <p><b>成功后把实体的 status / version 同步到库里的新值</b>。实体继承 {@link BaseEntity}，带 {@code @Version}：
 * 门的 CAS 已把 version 加 1，调用方接着 {@code updateById} 写其它字段时若还拿着旧 version，
 * 乐观锁会让那条 UPDATE 静默影响 0 行 —— 不报错，字段就是没写进去。
 *
 * <p>流水由门写（label = reason），调用方不要再手写 {@code appendStatusLog}，否则时间线重复。
 */
@Component
public class TradeStatusWriter {

    /** 订单改造 D2：建单后刷新门店订单的投影列（测试里手工构造时可以没有） */
    private StoreOrderProjection projection;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setProjection(StoreOrderProjection projection) {
        this.projection = projection;
    }

    private ai.neargo.shop.trade.order.printing.service.OrderPrintFactService printFacts;
    @org.springframework.beans.factory.annotation.Autowired
    public void setPrintFacts(ai.neargo.shop.trade.order.printing.service.OrderPrintFactService facts) {this.printFacts=facts;}
    /** 货离开门店的几步：发货、商家配送、核销、送达。预售的货没入库就不让走 */
    private static final Set<OrderEvent> HANDS_OVER = Set.of(OrderEvent.SHIPPED, OrderEvent.SHIP_BY_MERCHANT,
            OrderEvent.VERIFIED, OrderEvent.DELIVERED_BY_MERCHANT);

    private StockPort stock;

    @Autowired(required = false)
    public void setStock(StockPort stock) {
        this.stock = stock;
    }

    private OrderItemMapper items;

    /** 手工构造的测试里可以没有，那时不看件数 */
    @Autowired(required = false)
    public void setItems(OrderItemMapper items) {
        this.items = items;
    }

    private final StateTransitionGate gate;
    private final StatusCasMapper casMapper;
    private final OrderStatusLogMapper channelLogs;
    private PaymentMapper orderMapper;
    private OrderPointsClosureFlowService pointsClosure;

    public TradeStatusWriter(StatusCasMapper casMapper, OrderStatusLogMapper logMapper) {
        this.casMapper = casMapper;
        this.channelLogs = logMapper;
        this.gate = new StateTransitionGate(new MybatisStatusStore(casMapper), new StatusLogStore(logMapper),
                SignalPublisher.NONE);
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setPointsClosure(PaymentMapper orders, OrderPointsClosureFlowService closure) {
        this.orderMapper = orders;
        this.pointsClosure = closure;
    }

    /** 支付单迁移。流水锚在支付单号上（不进子单时间线） */
    public Fired<PaymentStatus, PaymentEvent> payment(OrdOrder order, PaymentEvent event, Actor actor,
                                                      String operatorNo, StatusNote note, PaymentContext ctx) {
        Fired<PaymentStatus, PaymentEvent> f = gate.apply(PaymentMachine.MACHINE, PaymentStatus.class,
                new Command<>(Aggregate.PAYMENT, order.getPayGroupNo(), order.getPayGroupNo(), event, actor,
                        operatorNo, note, ctx));
        sync(order, f.changed());
        order.setStatus(f.to().name());
        if (f.changed() && projection != null) projection.payGroup(order.getPayGroupNo());
        return f;
    }

    /** 订单（子单）迁移。流水锚在子单号上（进订单时间线） */
    public Fired<OrderStatus, OrderEvent> order(OrdSubOrder sub, OrderEvent event, Actor actor,
                                                String operatorNo, StatusNote note, OrderContext ctx) {
        if (event == OrderEvent.PREPARE) {
            return prepareOrder(sub, actor, operatorNo, note, ctx);
        }
        if (HANDS_OVER.contains(event)) {
            requireGoodsLeft(sub);
        }
        if (HANDS_OVER.contains(event) && stock != null && stock.awaitingArrival(sub.getStoreOrderNo())) {
            throw BizException.of(ErrorCode.PRESALE_NOT_ARRIVED);
        }
        if (event == OrderEvent.VERIFIED || event == OrderEvent.DELIVERED_BY_MERCHANT) {
            /*
             * 收口边的「有没有进行中售后」由写入口自己查，不信调用方传进来的上下文。
             *
             * 状态机上的 NO_OPEN_AFTER_SALE 守卫读的是 ctx —— 而核销的调用点（自提核销、团长核销、
             * 行业核销）传的一律是 authorizedOnly()，openAfterSale 恒为 false。只在机器上加守卫、
             * 不在这里补事实，守卫就永远不会触发。只补不清：调用方已经判出「有售后」的照样算。
             */
            ctx = ctx.withOpenAfterSale(ctx.openAfterSale() || hasOpenAfterSale(sub.getStoreOrderNo()));
        }
        Fired<OrderStatus, OrderEvent> f = gate.apply(OrderMachine.MACHINE, OrderStatus.class,
                new Command<>(Aggregate.ORDER, sub.getStoreOrderNo(), sub.getStoreOrderNo(), event, actor,
                        operatorNo, note, ctx));
        sync(sub, f.changed());
        sub.setStatus(f.to().name());
        if (f.changed() && projection != null) projection.storeOrder(sub.getStoreOrderNo());
        if (f.changed() && f.to() == OrderStatus.CANCELLED && printFacts != null) {
            // 订单改造 K3：单店零售单没有合并支付单，对外单号就是门店订单号
            printFacts.recordControl(sub.getPayGroupNo() != null ? sub.getPayGroupNo() : sub.getStoreOrderNo(),
                sub.getStoreOrderNo(),"CANCELLED",
                "CANCEL:"+sub.getStoreOrderNo()+":"+sub.getVersion(),java.time.Instant.now());
        }
        if (f.changed() && f.to() == OrderStatus.COMPLETED) {
            // 售后期起算点（TDD-订单状态机 AC21）。所有到 COMPLETED 的路径都经这里（步 4）
            long now = System.currentTimeMillis();
            ai.neargo.common.data.scope.DataScopeContext.executeWithoutScope(
                    () -> casMapper.markOrderCompleted(sub.getStoreOrderNo(), now));
            sub.setCompletedAt(now);
            if (orderMapper != null && pointsClosure != null && sub.getPayGroupNo() != null) {
                var root = DataScopeContext.executeWithoutScope(() -> orderMapper.selectOne(
                        Wrappers.<OrdOrder>lambdaQuery().eq(OrdOrder::getPayGroupNo, sub.getPayGroupNo())));
                if (root != null && Boolean.TRUE.equals(root.getPointsIntegrated()))
                    pointsClosure.finalizeSubOrder(sub.getStoreOrderNo());
            }
        }
        return f;
    }

    /** Original channel fulfillment uses a proof-gated CAS and the same order state machine. */
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER, propagation = Propagation.MANDATORY)
    public Fired<OrderStatus, OrderEvent> channelFulfillment(
            OrdSubOrder sub, String fulfillmentNo, String kind, String actorNo, StatusNote note,
            boolean buyerConfirm) {
        if (!"CHANNEL".equals(sub.getAdmissionKind()) || fulfillmentNo == null || fulfillmentNo.isBlank()
                || !List.of("DELIVERY_HANDOVER", "PICKUP", "DINE_IN").contains(kind))
            throw BizException.of(ErrorCode.CONFLICT);
        boolean delivery = "DELIVERY_HANDOVER".equals(kind);
        long completionTime = System.currentTimeMillis();
        var channelStore = new StatusStore() {
            @Override public String load(Aggregate aggregate, String no) {
                if (aggregate != Aggregate.ORDER || !sub.getStoreOrderNo().equals(no))
                    throw BizException.of(ErrorCode.CONFLICT);
                return DataScopeContext.executeWithoutScope(() -> casMapper.orderStatus(no));
            }
            @Override public boolean cas(Aggregate aggregate, String no, String from, String to) {
                boolean valid = delivery ? OrdSubOrder.WAIT_FULFILL.equals(from) && "FULFILLING".equals(to)
                        : List.of(OrdSubOrder.WAIT_FULFILL, "FULFILLING").contains(from)
                          && List.of("FULFILLING", "COMPLETED").contains(to);
                if (aggregate != Aggregate.ORDER || !sub.getStoreOrderNo().equals(no) || !valid) return false;
                return DataScopeContext.executeWithoutScope(() -> {
                    String code = IndustryFulfillmentCodes.kind(kind);
                    Long proofId = casMapper.lockChannelProof(no, fulfillmentNo, code);
                    return proofId != null && casMapper.casChannelFulfillment(proofId, no, fulfillmentNo, code,
                            from, to, java.time.LocalDateTime.now(), completionTime) == 1;
                });
            }
        };
        var guardedGate = new StateTransitionGate(channelStore, new StatusLogStore(channelLogs), SignalPublisher.NONE);
        var ctx = OrderContext.authorizedOnly().withRequireBuyerConfirm(buyerConfirm)
                .withOpenAfterSale(hasOpenAfterSale(sub.getStoreOrderNo()));
        var result = guardedGate.apply(OrderMachine.MACHINE, OrderStatus.class,
                new Command<>(Aggregate.ORDER, sub.getStoreOrderNo(), sub.getStoreOrderNo(),
                        delivery ? OrderEvent.SHIP_BY_MERCHANT : OrderEvent.VERIFIED,
                        Actor.MERCHANT, actorNo, note, ctx));
        sync(sub, result.changed());
        sub.setStatus(result.to().name());
        if (result.changed() && result.to() == OrderStatus.COMPLETED) sub.setCompletedAt(completionTime);
        return result;
    }

    /** 售后占位或存量未收口售后行，任一即算「有进行中售后」（与发货侧 {@code MybatisShipmentReadStore} 同口径）。 */
    private boolean hasOpenAfterSale(String subOrderNo) {
        return DataScopeContext.executeWithoutScope(() -> casMapper.openAfterSaleNo(subOrderNo) != null
                || casMapper.countOpenAfterSales(subOrderNo) > 0);
    }

    /**
     * 件数都退完的零售单，没有东西可备、可交。平常这时订单已经是「已退款」，走不到这里；
     * 运费还没退、收尾还没做完的，靠这一关。行业单由自己的履约记录收尾，不在这里判。
     */
    private void requireGoodsLeft(OrdSubOrder sub) {
        if (items == null || sub.getCaller() != null && !StoreOrderValues.Caller.RETAIL.equals(sub.getCaller())) {
            return;
        }
        List<OrdItem> lines = DataScopeContext.executeWithoutScope(() -> items.selectList(
                Wrappers.<OrdItem>lambdaQuery().eq(OrdItem::getStoreOrderNo, sub.getStoreOrderNo())));
        if (!lines.isEmpty() && lines.stream().allMatch(line -> line.remainingQty() == 0)) {
            throw BizException.of(ErrorCode.ORDER_STATE_ILLEGAL);
        }
    }

    /** 调用方持事务；当前读与条件写先完成，门只为实际首次备货记一次流水。 */
    private Fired<OrderStatus, OrderEvent> prepareOrder(OrdSubOrder sub, Actor actor,
                                                       String operatorNo, StatusNote note, OrderContext ctx) {
        OrdSubOrder current = DataScopeContext.executeWithoutScope(
                () -> casMapper.lockOrder(sub.getStoreOrderNo()));
        if (current == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        if (actor != Actor.MERCHANT || !ctx.authorized()) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        BeanUtils.copyProperties(current, sub);
        OrderStatus status = OrderStatus.valueOf(current.getStatus());
        if (current.getPreparedAt() != null) {
            return new Fired<>(status, status, OrderEvent.PREPARE, actor, List.of());
        }
        OrderMachine.MACHINE.fire(status, OrderEvent.PREPARE, actor, ctx);
        requireGoodsLeft(current);
        long at = System.currentTimeMillis();
        int rows = DataScopeContext.executeWithoutScope(
                () -> casMapper.prepareIfEligible(sub.getStoreOrderNo(), at));
        if (rows != 1) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        Fired<OrderStatus, OrderEvent> fired = gate.apply(OrderMachine.MACHINE, OrderStatus.class,
                new Command<>(Aggregate.ORDER, sub.getStoreOrderNo(), sub.getStoreOrderNo(), OrderEvent.PREPARE,
                        actor, operatorNo, note, ctx));
        sub.setPreparedAt(at);
        sync(sub, true);
        return fired;
    }

    /** 改单号：发货单没有自己的状态行，旧的那次发货只留这条流水。label 列 64 字，旧单号放前面保证不被截掉。 */
    public void waybillCorrected(OrderDispatch old, Actor actor, String operatorNo, String reason) {
        new StatusLogStore(channelLogs).append(new TransitionLog.Entry(Aggregate.SHIPMENT, old.shipmentNo(),
                old.subOrderNo(), "CORRECT_WAYBILL", "SHIPPED", "VOIDED", actor, operatorNo,
                OrderLogAction.WAYBILL_CORRECTED.note(old.waybillNo(), reason).cut(StatusLogStore.LABEL_WIDTH)));
    }

    /** 售后单迁移（步 5.6）。流水锚在子单号上（进订单时间线），取代手写的 setStatus + appendLog */
    public Fired<AfterSaleStatus, AfterSaleEvent> afterSale(OrdAfterSale as, AfterSaleEvent event, Actor actor,
                                                            String operatorNo, StatusNote note, AfterSaleContext ctx) {
        Fired<AfterSaleStatus, AfterSaleEvent> f = gate.apply(AfterSaleMachine.MACHINE, AfterSaleStatus.class,
                new Command<>(Aggregate.AFTER_SALE, as.getAfterSaleNo(), as.getStoreOrderNo(), event, actor,
                        operatorNo, note, ctx));
        sync(as, f.changed());
        as.setStatus(f.to().name());
        return f;
    }

    private static void sync(BaseEntity e, boolean changed) {
        if (changed && e.getVersion() != null) {
            e.setVersion(e.getVersion() + 1);
        }
    }
}
