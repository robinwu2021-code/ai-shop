package ai.neargo.shop.trade.delivery;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.spi.product.GoodsTypes;
import ai.neargo.shop.store.entity.OrdFulfillmentUnit;
import ai.neargo.shop.store.mapper.FulfillmentMappers.FulfillmentUnitMapper;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.StoreOrderIndustryPolicy;
import ai.neargo.shop.trade.order.StoreOrderValues.Admission;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.support.DerivedNumbers;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * 付清后每一份东西交付了没有（TDD-付清后按商品种类交接 §2.2、§2.3）：待交付单元 {@code ord_fulfillment_unit} 只由这里写。
 *
 * <p>按订单现状对齐，不按事件增减：该做多少份就有多少份，重复调用不会多出来。编号由订单行算出，唯一键兜底。
 *
 * <p>登记失败不吞：和付清在同一个事务里，一起回滚。「收了钱却没有待交付记录」没有别的地方补得回来，
 * 而付清可以重试（收银员再按一次、支付通道重推）。
 */
@Component
public class OrderLineDelivery {

    private static final Result NOTHING = new Result(false);
    private static final Set<String> CLOSED = Set.of(OrdSubOrder.CANCELLED, OrdSubOrder.REFUNDED);

    private final OrderItemMapper items;
    private final FulfillmentUnitMapper units;

    public OrderLineDelivery(OrderItemMapper items, FulfillmentUnitMapper units) {
        this.items = items;
        this.units = units;
    }

    /** @param servicePending 有没有还没做完的服务 */
    public record Result(boolean servicePending) {
    }

    /**
     * 让待交付单元与订单现状一致：该做 = 数量 − 已退数量，订单关闭了就是 0；少了补建，多了作废没人动过的。
     *
     * <p>在交易库事务里、锁住这张订单之后调；付清、接单或退款记账之后才调 —— 转状态之前订单还是待付款，
     * 从状态看不出钱收没收齐，由调用方保证。
     */
    public Result sync(OrdSubOrder order) {
        // 行业的单由行业库记交付；退役前的服务执行单另有自己的执行记录（ADR-072）
        if (StoreOrderIndustryPolicy.industry(order.getCaller())
                || OrdSubOrder.SERVICE_EXECUTION.equals(order.getFulfillmentAuthority())) {
            return NOTHING;
        }
        return DataScopeContext.executeWithoutScope(() -> align(order));
    }

    private Result align(OrdSubOrder order) {
        List<OrdItem> lines = items.selectList(Wrappers.<OrdItem>lambdaQuery()
                .eq(OrdItem::getStoreOrderNo, order.getStoreOrderNo()).orderByAsc(OrdItem::getId));
        boolean counter = Admission.STORE_SALE.equals(order.getAdmissionKind());
        // 线上与渠道的实物走发货、自提那一套；一张单里只要有实物就整单不登记（步骤 8 再做）
        if (!counter && lines.stream().anyMatch(OrderLineDelivery::goods)) {
            return NOTHING;
        }
        List<OrdItem> tracked = lines.stream().filter(l -> goods(l) || service(l)).toList();
        if (tracked.isEmpty()) {
            return NOTHING;
        }
        tracked.forEach(line -> number(order, line));
        Map<String, List<OrdFulfillmentUnit>> existing = units.selectList(Wrappers.<OrdFulfillmentUnit>lambdaQuery()
                        .eq(OrdFulfillmentUnit::getTenantNo, order.getTenantNo())
                        .in(OrdFulfillmentUnit::getSourceLineNo, tracked.stream().map(OrdItem::getLineNo).toList()))
                .stream().collect(Collectors.groupingBy(OrdFulfillmentUnit::getSourceLineNo));
        boolean closed = CLOSED.contains(order.getStatus());
        boolean pending = false;
        for (OrdItem line : tracked) {
            int due = closed ? 0 : line.getQty() - Objects.requireNonNullElse(line.getRefundedQty(), 0);
            var left = align(order, line, due, existing.getOrDefault(line.getLineNo(), List.of()));
            pending |= service(line) && left.stream().anyMatch(u -> !state(u).settled());
        }
        return new Result(pending);
    }

    /** 对齐一行，返回对齐以后这一行的单元 */
    private List<OrdFulfillmentUnit> align(OrdSubOrder order, OrdItem line, int due, List<OrdFulfillmentUnit> existing) {
        var now = new ArrayList<>(existing);
        int live = existing.stream().filter(u -> state(u) != DeliveryUnitState.VOIDED)
                .mapToInt(OrdFulfillmentUnit::getQuantity).sum();
        int next = existing.stream().mapToInt(OrdFulfillmentUnit::getUnitOrdinal).max().orElse(0) + 1;
        if (goods(line)) {
            // 柜台的货当场拿走，一行一条
            if (live < due) {
                now.add(add(order, line, next, due - live, DeliveryUnitState.DONE));
            }
            return now;
        }
        for (; live < due; live++) {
            // 一份一条，才能分次核销、分给不同的工单
            now.add(add(order, line, next++, 1, DeliveryUnitState.PENDING));
        }
        for (var unit : existing.stream().sorted(Comparator.comparing(OrdFulfillmentUnit::getUnitOrdinal).reversed())
                .filter(u -> state(u) == DeliveryUnitState.PENDING).toList()) {
            if (live - unit.getQuantity() < due) {
                break;
            }
            live -= unit.getQuantity();
            cancel(unit);
        }
        return now;
    }

    /** 老写法建的行没有行号；单元按行号找，先补上 */
    private void number(OrdSubOrder order, OrdItem line) {
        if (line.getLineNo() != null) {
            return;
        }
        String lineNo = DerivedNumbers.line(order.getStoreOrderNo(), String.valueOf(line.getId()));
        items.update(null, Wrappers.<OrdItem>lambdaUpdate().eq(OrdItem::getId, line.getId())
                .set(OrdItem::getLineNo, lineNo));
        line.setLineNo(lineNo);
    }

    private OrdFulfillmentUnit add(OrdSubOrder order, OrdItem line, int ordinal, int quantity, DeliveryUnitState state) {
        var unit = new OrdFulfillmentUnit();
        unit.setTenantNo(order.getTenantNo());
        unit.setUnitNo(DerivedNumbers.deliveryUnit(line.getLineNo(), ordinal));
        unit.setEntityNo(order.getEntityNo());
        unit.setStoreNo(order.getStoreNo());
        unit.setCaller(order.getCaller());
        unit.setPayGroupNo(order.getPayGroupNo());
        unit.setStoreOrderNo(order.getStoreOrderNo());
        unit.setSourceLineNo(line.getLineNo());
        unit.setOrderItemId(line.getId());
        unit.setUnitOrdinal(ordinal);
        unit.setOrderedUnits(goods(line) ? 1 : line.getQty());
        unit.setQuantity(quantity);
        unit.setSourceKind("STORE_ORDER");
        unit.setSkuNo(line.getSkuNo());
        unit.setState(state.name());
        if (state == DeliveryUnitState.DONE) {
            unit.setDoneQty(BigDecimal.valueOf(quantity));
            unit.setFinishedAt(LocalDateTime.now());
        }
        units.insert(unit);
        return unit;
    }

    private void cancel(OrdFulfillmentUnit unit) {
        units.update(null, Wrappers.<OrdFulfillmentUnit>lambdaUpdate().eq(OrdFulfillmentUnit::getId, unit.getId())
                .set(OrdFulfillmentUnit::getState, DeliveryUnitState.VOIDED.name())
                .setSql("voided_qty = quantity").setSql("version = version + 1"));
        unit.setState(DeliveryUnitState.VOIDED.name());
    }

    private static DeliveryUnitState state(OrdFulfillmentUnit unit) {
        return DeliveryUnitState.valueOf(unit.getState());
    }

    private static boolean service(OrdItem line) {
        return GoodsTypes.SERVICE.equals(line.getCategoryType());
    }

    /** 实物，含自行录入、没有种类的行；老订单里不认得的种类也当面拿走，按实物算 */
    private static boolean goods(OrdItem line) {
        return !service(line) && !GoodsTypes.CARD.equals(line.getCategoryType())
                && !GoodsTypes.VIRTUAL.equals(line.getCategoryType());
    }
}
