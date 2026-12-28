package ai.neargo.shop.trade.order;

import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.StoreOrderValues.Admission;
import ai.neargo.shop.trade.order.StoreOrderValues.Caller;
import ai.neargo.shop.trade.order.StoreOrderValues.Kind;
import ai.neargo.shop.trade.order.projection.StoreOrderChannel;
import ai.neargo.shop.trade.order.projection.StoreOrderProjection;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

/**
 * 门店订单唯一的写入点。各建单流程自己组装订单字段，落库都经这里：补齐类型、受理方式、行业的默认值并校验取值，
 * 推导下单渠道，写库，刷新投影列。{@code StoreOrderWriteGateTest} 保证生产代码里没有别处直接 insert。
 */
public final class StoreOrderWriter {

    private StoreOrderWriter() {}

    /**
     * @param projection 投影刷新入口；没装配时传 null
     */
    public static void insert(BaseMapper<OrdSubOrder> mapper, StoreOrderProjection projection, OrdSubOrder sub) {
        insert(mapper, projection, sub, false);
    }

    /** @param staffPlaced 店员替顾客下的单，见 {@link StoreOrderChannel#of(String, String, boolean)} */
    public static void insert(BaseMapper<OrdSubOrder> mapper, StoreOrderProjection projection, OrdSubOrder sub,
                              boolean staffPlaced) {
        insert(mapper, projection, sub, staffPlaced, null);
    }

    /** freshGroup 仅限同一事务中刚插入的支付组。重放、收款和结账仍从数据库刷新。 */
    public static void insert(BaseMapper<OrdSubOrder> mapper, StoreOrderProjection projection, OrdSubOrder sub,
                              boolean staffPlaced, OrdOrder freshGroup) {
        // 三列不写时库里各有默认或按零售处理；在这里写明，列表与统计不用再猜空值
        if (sub.getOrderKind() == null) sub.setOrderKind(Kind.NORMAL);
        if (sub.getAdmissionKind() == null) sub.setAdmissionKind(Admission.LEGACY_FUNDED);
        if (sub.getCaller() == null) sub.setCaller(Caller.RETAIL);
        require(Kind.ALL.contains(sub.getOrderKind()), "order_kind", sub.getOrderKind());
        require(Admission.ALL.contains(sub.getAdmissionKind()), "admission_kind", sub.getAdmissionKind());
        require(Caller.ALL.contains(sub.getCaller()), "caller", sub.getCaller());
        sub.setOrderChannel(StoreOrderChannel.of(sub.getAdmissionKind(), sub.getFulfillment(), staffPlaced));
        boolean initialized = initializeBatch(sub, freshGroup);
        mapper.insert(sub);
        if (!initialized && projection != null) projection.storeOrder(sub.getStoreOrderNo());
    }

    // 对应 StoreOrderProjectionSql 的 WAIT_PAY 分支。新点菜单不会是已收款的 NORMAL 结账单。
    private static boolean initializeBatch(OrdSubOrder sub, OrdOrder group) {
        if (group == null || !Kind.DINE_BATCH.equals(sub.getOrderKind())
                || !OrdSubOrder.WAIT_PAY.equals(sub.getStatus()) || !OrdOrder.WAIT_PAY.equals(group.getStatus())
                || group.getPaidAt() != null || group.getPayDeadlineAt() != null
                || !Admission.LEGACY_FUNDED.equals(sub.getAdmissionKind())
                || group.getPayGroupNo() == null || !group.getPayGroupNo().equals(sub.getPayGroupNo())
                || group.getTenantNo() == null || !group.getTenantNo().equals(sub.getTenantNo())
                || group.getCurrency() == null) return false;
        sub.setCurrency(group.getCurrency());
        sub.setPaidAt(null);
        sub.setPayDeadlineAt(null);
        sub.setPayableSealedAt(null);
        sub.setPayScene(group.getPayScene());
        sub.setReceiptProvenance(group.getReceiptProvenance());
        sub.setOfflineConfirmedBy(group.getOfflineConfirmedBy());
        sub.setOfflineConfirmedAt(group.getOfflineConfirmedAt());
        sub.setClientOrderNo(group.getClientOrderNo());
        sub.setInvoiceTiming(group.getInvoiceTiming());
        sub.setPointsIntegrated(Boolean.TRUE.equals(group.getPointsIntegrated()) ? 1 : 0);
        sub.setPayState("UNPAID");
        sub.setPayStage("NONE");
        sub.setProgress(StoreOrderChannel.STORE.equals(sub.getOrderChannel()) ? "NONE" : "NEW");
        return true;
    }

    private static void require(boolean ok, String column, String value) {
        if (!ok) throw new IllegalStateException("ord_store_order." + column + " 取值未登记：" + value);
    }
}
