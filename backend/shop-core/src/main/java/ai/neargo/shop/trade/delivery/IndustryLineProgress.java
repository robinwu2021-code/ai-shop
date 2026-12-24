package ai.neargo.shop.trade.delivery;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.store.entity.OrdFulfillmentUnit;
import ai.neargo.shop.store.mapper.FulfillmentMappers.FulfillmentUnitMapper;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.support.DerivedNumbers;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 行业单每行累计交了几份、不用再交几份：{@code ord_fulfillment_unit} 一个订单行一条，不按份拆。
 *
 * <p>零售、美业的待交付单元也在这张表（{@link OrderLineDelivery}），靠 {@code source_kind} 分开。
 * 状态不写 {@code PENDING}：服务认领按它列单，写了会把餐饮的菜列进去。
 *
 * <p>写之前调用方已经锁住这张订单。
 */
@Component
public class IndustryLineProgress {
    /** {@code source_kind}：行业单的交付进度 */
    public static final String SOURCE_KIND = "INDUSTRY_ORDER";
    private static final Progress NONE = new Progress(BigDecimal.ZERO, BigDecimal.ZERO);

    private final OrderItemMapper items;
    private final FulfillmentUnitMapper units;

    public IndustryLineProgress(OrderItemMapper items, FulfillmentUnitMapper units) {
        this.items = items;
        this.units = units;
    }

    /**
     * @param done   累计交了几份
     * @param voided 后付单退掉、不用再交的几份
     */
    public record Progress(BigDecimal done, BigDecimal voided) {
    }

    public Progress of(OrdItem item) {
        var unit = find(item);
        return unit == null ? NONE : new Progress(unit.getDoneQty(), unit.getVoidedQty());
    }

    /** @param cumulative 累计到多少，不是这次新增多少 */
    public void deliver(OrdSubOrder order, OrdItem item, BigDecimal cumulative, String actorNo) {
        save(order, item, new Progress(cumulative, of(item).voided()), actorNo);
    }

    /** @param more 这次又有几份不用再交 */
    public void release(OrdSubOrder order, OrdItem item, BigDecimal more, String actorNo) {
        var now = of(item);
        save(order, item, new Progress(now.done(), now.voided().add(more)), actorNo);
    }

    private OrdFulfillmentUnit find(OrdItem item) {
        if (item.getLineNo() == null) return null;
        return DataScopeContext.executeWithoutScope(() -> units.selectOne(Wrappers.<OrdFulfillmentUnit>lambdaQuery()
                .eq(OrdFulfillmentUnit::getTenantNo, item.getTenantNo())
                .eq(OrdFulfillmentUnit::getSourceLineNo, item.getLineNo())
                .eq(OrdFulfillmentUnit::getUnitOrdinal, 1).eq(OrdFulfillmentUnit::getSourceKind, SOURCE_KIND)));
    }

    private void save(OrdSubOrder order, OrdItem item, Progress progress, String actorNo) {
        OrderLineDelivery.number(items, order, item);
        var known = find(item);
        var unit = known == null ? create(order, item, actorNo) : known;
        var state = state(item, progress);
        unit.setDoneQty(progress.done());
        unit.setVoidedQty(progress.voided());
        unit.setState(state.name());
        if (state == DeliveryUnitState.DONE) unit.setFinishedAt(LocalDateTime.now());
        unit.setUpdatedBy(actorNo);
        if ((known == null ? units.insert(unit) : units.updateById(unit)) != 1)
            throw new IllegalStateException("Delivery progress changed under the order lock: " + unit.getUnitNo());
    }

    private static DeliveryUnitState state(OrdItem item, Progress progress) {
        if (progress.done().add(progress.voided()).compareTo(item.getSaleQuantity()) < 0)
            return DeliveryUnitState.DOING;
        return progress.done().signum() > 0 ? DeliveryUnitState.DONE : DeliveryUnitState.VOIDED;
    }

    private static OrdFulfillmentUnit create(OrdSubOrder order, OrdItem item, String actorNo) {
        var unit = new OrdFulfillmentUnit();
        unit.setTenantNo(item.getTenantNo());
        unit.setUnitNo(DerivedNumbers.deliveryUnit(item.getLineNo(), 1));
        unit.setEntityNo(order.getEntityNo());
        unit.setStoreNo(order.getStoreNo());
        unit.setCaller(order.getCaller());
        unit.setPayGroupNo(order.getPayGroupNo());
        unit.setStoreOrderNo(order.getStoreOrderNo());
        unit.setSourceLineNo(item.getLineNo());
        unit.setOrderItemId(item.getId());
        unit.setUnitOrdinal(1);
        unit.setOrderedUnits(1);
        unit.setQuantity(item.getQty());
        unit.setSourceKind(SOURCE_KIND);
        unit.setSourceComponentRef(item.getSourceComponentRef());
        unit.setSkuNo(item.getSkuNo());
        unit.setVersion(0L);
        unit.setDeleted(0);
        unit.setCreatedBy(actorNo);
        return unit;
    }
}
