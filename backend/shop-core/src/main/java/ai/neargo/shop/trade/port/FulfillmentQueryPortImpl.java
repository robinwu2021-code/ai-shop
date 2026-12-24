package ai.neargo.shop.trade.port;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.trade.order.StoreOrderValues.Caller;
import ai.neargo.shop.trade.order.machine.order.OrderContext;
import ai.neargo.shop.trade.order.machine.order.OrderEvent;
import ai.neargo.shop.trade.order.statemachine.Actor;
import ai.neargo.shop.trade.order.policy.LegacyOrderStateCompatibility;

import ai.neargo.shop.spi.trade.FulfillmentQueryPort;
import ai.neargo.shop.spi.trade.OrderEvents;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdStatusLog;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.event.SubOrderCompletion;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.OrderStatusLogMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.spi.user.UserQueryPort;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/**
 * {@link FulfillmentQueryPort} 实现。**订单状态的唯一写入口仍在 trade**。
 *
 * <p>返回给 fulfillment 的结构在这里就已经裁剪掉金额与完整手机号 ——
 * 越权防线④不只在 VO 层，跨模块边界上也拦一道：下游模块拿不到的东西，
 * 无论它怎么写都泄漏不了。
 *
 * <p><b>为什么这里要 {@code executeWithoutScope}</b>：{@code ord_sub_order} 是**一表三维**
 * （user / merchant / pickup）。会话是商家时，数据域拦截器按 {@code entity_no} 过滤 ——
 * 而自提点要看的恰恰是「**别家商家**的货到我点上」，那些行的 entity_no 不是他。
 * 拦截器一过滤，核销台就永远查不到别家的单，症状是「扫码提示码不存在」。
 * 因此这里显式豁免行级维度，改由**方法参数里的 {@code pickupNo} + 上层
 * {@code PickupService.requireScope} 的作用域校验**来保证只看得到自己的点。
 * 换句话说：过滤条件从「拦截器按会话维度」换成「显式参数 + 显式校验」，不是取消过滤。
 */
@Component
public class FulfillmentQueryPortImpl implements FulfillmentQueryPort {

    /**
     * 微信发货信息录入。setter 注入：{@code shop-core} 单独跑测试时没有 paybridge，
     * 缺了不该让交易域起不来 —— 但缺了就不会上报，所以 {@link #notifyShipping} 里要喊一声。
     */
    private ai.neargo.shop.spi.trade.ShippingUploadPort shippingUploadPort;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setShippingUploadPort(ai.neargo.shop.spi.trade.ShippingUploadPort port) {
        this.shippingUploadPort = port;
    }

    /** 把「可以向微信报发货了」交给上报台账。不在这里发请求 —— 一次网络抖动不该让到货登记失败 */
    private void notifyShipping(OrdSubOrder sub) {
        if (shippingUploadPort == null) {
            WXSHIP_LOG.error("[wxship] 装配里没有 ShippingUploadPort，子单 {} 不会上报 —— 这笔钱会结不出来",
                    sub.getStoreOrderNo());
            return;
        }
        shippingUploadPort.enqueue(sub.getPayGroupNo(), sub.getStoreOrderNo(), sub.getFulfillment());
    }

    private static final org.slf4j.Logger WXSHIP_LOG =
            org.slf4j.LoggerFactory.getLogger(FulfillmentQueryPortImpl.class);


    private final StoreOrderMapper subOrderMapper;
    private final OrderItemMapper itemMapper;
    private final OrderStatusLogMapper statusLogMapper;
    private final UserQueryPort userPort;
    private final OutboxEventBus eventBus;

    /** 状态写入口（TDD-订单状态机 §2B） */
    private ai.neargo.shop.trade.order.transition.TradeStatusWriter statusWriter;

    @org.springframework.beans.factory.annotation.Autowired
    public void setStatusWriter(ai.neargo.shop.trade.order.transition.TradeStatusWriter statusWriter) {
        this.statusWriter = statusWriter;
    }

    public FulfillmentQueryPortImpl(StoreOrderMapper subOrderMapper, OrderItemMapper itemMapper,
                                    OrderStatusLogMapper statusLogMapper, UserQueryPort userPort,
                                    OutboxEventBus eventBus) {
        this.subOrderMapper = subOrderMapper;
        this.itemMapper = itemMapper;
        this.statusLogMapper = statusLogMapper;
        this.userPort = userPort;
        this.eventBus = eventBus;
    }

    @Override
    public Optional<PickupOrder> findByVerifyCode(String verifyCode) {
        if (verifyCode == null || verifyCode.isBlank()) {
            return Optional.empty();
        }
        OrdSubOrder sub = DataScopeContext.executeWithoutScope(() ->
                subOrderMapper.selectOne(Wrappers.<OrdSubOrder>lambdaQuery()
                        .eq(OrdSubOrder::getVerifyCode, verifyCode).last("limit 1")));
        return Optional.ofNullable(sub).map(this::toPickupOrder);
    }

    @Override
    public List<PickupOrder> ordersOfPickup(String pickupNo, String status) {
        var w = Wrappers.<OrdSubOrder>lambdaQuery().eq(OrdSubOrder::getPickupNo, pickupNo);
        if (status != null && !status.isBlank()) {
            w.eq(OrdSubOrder::getStatus, status);
        } else {
            // 默认只给「还没取走的」：核销台关心的是待办，不是历史
            w.in(OrdSubOrder::getStatus, List.of(OrdSubOrder.WAIT_FULFILL, OrdSubOrder.FULFILLING));
        }
        w.orderByDesc(OrdSubOrder::getId);
        return DataScopeContext.executeWithoutScope(() -> subOrderMapper.selectList(w))
                .stream().map(this::toPickupOrder).toList();
    }

    @Override
    public List<PickupOrder> ordersOfGroup(String groupNo, String status) {
        if (groupNo == null || groupNo.isBlank()) {
            return List.of();
        }
        var w = Wrappers.<OrdSubOrder>lambdaQuery().eq(OrdSubOrder::getGroupNo, groupNo);
        if (status != null && !status.isBlank()) {
            w.eq(OrdSubOrder::getStatus, status);
        } else {
            // 不传状态时给「还没取走的」—— 发起人打开这个页面就是要看还剩谁没来拿
            w.in(OrdSubOrder::getStatus, List.of(OrdSubOrder.WAIT_FULFILL, OrdSubOrder.FULFILLING));
        }
        w.orderByDesc(OrdSubOrder::getId);
        return DataScopeContext.executeWithoutScope(() -> subOrderMapper.selectList(w))
                .stream().map(this::toPickupOrder).toList();
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public boolean complete(String subOrderNo, String operatorNo, String label) {
        OrdSubOrder sub = DataScopeContext.executeWithoutScope(() ->
                subOrderMapper.selectOne(Wrappers.<OrdSubOrder>lambdaQuery()
                        .eq(OrdSubOrder::getStoreOrderNo, subOrderNo).last("limit 1")));
        if (sub == null || OrdSubOrder.COMPLETED.equals(sub.getStatus())) {
            return false;
        }
        // Source-owned orders must use their handover/code/receipt-aware owner, including degraded pickup.
        long owned = DataScopeContext.executeWithoutScope(() -> subOrderMapper.countIndustrySources(
                sub.getTenantNo(), sub.getEntityNo(), sub.getStoreNo(), sub.getPayGroupNo(), sub.getStoreOrderNo()));
        if (owned > 0) {
            throw BizException.of(ErrorCode.ORDER_STATE_ILLEGAL);
        }
        // 经状态机：核销一个已退款的单必须被拦下
        if (!LegacyOrderStateCompatibility.canTransit(LegacyOrderStateCompatibility.subOrderGraph(),
                sub.getStatus(), OrdSubOrder.COMPLETED)) {
            return false;
        }
        /*
         * 降级单：**核销不等于完成**（F-4）。
         *
         * 供货方就是自提点运营者时，核销那个「独立第三方」并不独立 ——
         * 自己发货、自己核销、自己证明送到了。这一单只剩买家能证明货到了手上，
         * 所以核销只把它推进到「配送中」，由买家的确认收货收口。
         *
         * 返回 false 而不是抛异常：核销台点了没反应会让店主反复点，
         * 而这不是错误、是这一单本来就该这么走。上层据此提示「已登记，待买家确认」。
         */
        /*
         * 核销方（商家 / 自提点 / 邻里团长）在状态机里都记 MERCHANT —— 它们都是「履约方」，
         * 归属已由调用方判过（PickupServiceImpl / GroupPickupServiceImpl）。
         */
        boolean degraded = sub.getRequireBuyerConfirm() != null && sub.getRequireBuyerConfirm() == 1;
        if (degraded) {
            if (!OrdSubOrder.FULFILLING.equals(sub.getStatus())) {
                statusWriter.order(sub, OrderEvent.VERIFIED, Actor.MERCHANT, operatorNo,
                        "已核销，等待买家确认收货", OrderContext.authorizedOnly().withRequireBuyerConfirm(true));
            }
            return false;
        }

        // ⚠️ **写路径同样要豁免**：核销是「商家把买家的单推进到已完成」，天然跨属主。
        // 不豁免的话，UPDATE 会被拼上当前会话的 user_no（店主自己），影响行数 0 ——
        // 而 updateById 返回 0 不会抛异常：核销接口返回成功、订单状态纹丝不动，
        // 店主以为核销了、顾客的单还卡在待取货。这是最难查的一类 bug，因为没有任何报错。
        // 门的 CAS 不带数据域（与此前这里的豁免同理：核销天然跨属主）
        statusWriter.order(sub, OrderEvent.VERIFIED, Actor.MERCHANT, operatorNo, label,
                OrderContext.authorizedOnly());

        // 核销是自提线走到终态的唯一出口：评价开放、结算解冻计时、通知用户都挂在这条事件上
        SubOrderCompletion.publishIfCompleted(eventBus, sub);
        return true;
    }

    private PickupOrder toPickupOrder(OrdSubOrder s) {
        // 还没交的单，自提台与分拣按没退的件数看；交完的照当时的件数显示
        boolean open = OrdSubOrder.WAIT_FULFILL.equals(s.getStatus()) || OrdSubOrder.FULFILLING.equals(s.getStatus());
        List<PickupOrder.Item> items = itemMapper.selectList(Wrappers.<OrdItem>lambdaQuery()
                        .eq(OrdItem::getStoreOrderNo, s.getStoreOrderNo())).stream()
                .filter(i -> !open || i.remainingQty() > 0)
                .map(i -> new PickupOrder.Item(i.getGoodsNo(), i.getSkuNo(), i.getTitle(),
                        i.getCover(), i.getSpec(), open ? i.remainingQty() : i.getQty() == null ? 0 : i.getQty()))
                .toList();

        var buyer = userPort.find(s.getUserNo());
        return new PickupOrder(s.getStoreOrderNo(), s.getVerifyCode(), s.getStatus(),
                s.getPickupNo(), s.getEntityNo(), s.getEntityName(),
                buyer.map(UserQueryPort.UserBrief::nickname).orElse("邻居"),
                buyer.map(UserQueryPort.UserBrief::phoneTail).orElse(""),
                s.getGroupNo(), serviceStoreNo(s), items);
    }

    /**
     * 零售到店核销单的消费门店。行业单（餐饮、美业）由行业自己的履约回执完成，{@link #complete} 会拒绝它们，
     * 所以不给门店号：核销台把它当成「没有这个码」，而不是查到之后抛错、连累同一批的其他单。
     */
    private static String serviceStoreNo(OrdSubOrder s) {
        boolean retail = s.getCaller() == null || Caller.RETAIL.equals(s.getCaller());
        return retail && Fulfillments.STORE_VERIFY.equals(s.getFulfillment()) ? s.getStoreNo() : null;
    }

    @Override
    @org.springframework.transaction.annotation.Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public List<String> markArrived(List<String> subOrderNos, String pickupNo, String operatorNo) {
        if (subOrderNos == null || subOrderNos.isEmpty()) {
            return List.of();
        }
        List<OrdSubOrder> rows = DataScopeContext.executeWithoutScope(() ->
                subOrderMapper.selectList(Wrappers.<OrdSubOrder>lambdaQuery()
                        .in(OrdSubOrder::getStoreOrderNo, subOrderNos)));

        List<String> moved = new java.util.ArrayList<>();
        for (OrdSubOrder sub : rows) {
            /*
             * 只认**本自提点**的单。不校验的话，一个自提点能把别家点的货标成到货，
             * 而那边的买家会收到「可以来取了」，白跑一趟。
             */
            if (pickupNo != null && !pickupNo.equals(sub.getPickupNo())) {
                continue;
            }
            // 幂等：已到货（FULFILLING）或已核销（COMPLETED）的重复点击是常态，静默跳过
            if (!OrdSubOrder.WAIT_FULFILL.equals(sub.getStatus())) {
                continue;
            }
            statusWriter.order(sub, OrderEvent.ARRIVED_AT_PICKUP, Actor.MERCHANT, operatorNo,
                    "已到自提点，可来取货", OrderContext.authorizedOnly());
            /*
             * **自提单的「发货」就是这一刻**，不是买家来取的那一刻
             * （微信 logistics_type=4 的语义是「商家已备货、用户可来取」）。
             * 等核销才报的话，微信那张「48 小时未发货」的表会先响 ——
             * 而那时看起来像是我们没发货，实际只是报晚了。见 WxLogisticsTypes 类注释。
             */
            notifyShipping(sub);
            moved.add(sub.getStoreOrderNo());
        }

        /*
         * 到货事件按买家聚合（一人一批一条）——同一买家这批里有三单的话，
         * 逐单发事件会让他收到三条「到货了」。事件与状态变更同事务（Outbox）。
         */
        rows.stream()
                .filter(s -> moved.contains(s.getStoreOrderNo()))
                .collect(java.util.stream.Collectors.groupingBy(OrdSubOrder::getUserNo,
                        java.util.LinkedHashMap::new,
                        java.util.stream.Collectors.mapping(OrdSubOrder::getStoreOrderNo,
                                java.util.stream.Collectors.toList())))
                .forEach((userNo, subNos) -> eventBus.publish(
                        new OrderEvents.SubOrdersArrived(userNo, pickupNo, subNos)));
        return moved;
    }

    @Override
    @org.springframework.transaction.annotation.Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public void reportException(String subOrderNo, String operatorNo, String label) {
        OrdSubOrder sub = DataScopeContext.executeWithoutScope(() ->
                subOrderMapper.selectOne(Wrappers.<OrdSubOrder>lambdaQuery()
                        .eq(OrdSubOrder::getStoreOrderNo, subOrderNo).last("limit 1")));
        if (sub == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        /*
         * 已核销的单不能再报异常：货已经交到买家手上，此时的短少/破损是售后问题，
         * 走售后有明确的责任认定，而这里只是自提点的留痕，两条路的处置完全不同。
         */
        if (OrdSubOrder.COMPLETED.equals(sub.getStatus())) {
            throw BizException.of(ErrorCode.ORDER_STATE_ILLEGAL);
        }
        /*
         * **只留痕，状态不动、钱不动。**
         * 短少/破损的责任在供货方还是承接方尚未定（矩阵 M4），自动退款等于默认平台兜底。
         * 买家在订单时间线上看得到这条，可以自己走售后。
         */
        appendLog(subOrderNo, sub.getStatus(), label, operatorNo);
    }

    /** 时间线留痕。状态原样传入 —— 留痕不等于状态迁移。 */
    private void appendLog(String subOrderNo, String status, String label, String operatorNo) {
        OrdStatusLog log = new OrdStatusLog();
        log.setSubOrderNo(subOrderNo);
        log.setStatus(status);
        log.setLabel(label);
        log.setOperatorType(operatorNo == null ? OrdStatusLog.BY_SYSTEM : OrdStatusLog.BY_MERCHANT);
        log.setOperatorNo(operatorNo);
        log.setAt(System.currentTimeMillis());
        log.setTenantNo("MAIN");
        log.setCreatedAt(java.time.LocalDateTime.now());
        statusLogMapper.insert(log);
    }
}
