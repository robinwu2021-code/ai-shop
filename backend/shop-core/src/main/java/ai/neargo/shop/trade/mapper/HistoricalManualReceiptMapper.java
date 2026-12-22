package ai.neargo.shop.trade.mapper;

import ai.neargo.shop.common.config.TradeTableMapper;
import ai.neargo.shop.trade.entity.OrdManualServiceAdmission;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;

import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 退役前的人工收款单（{@code admission_kind=MANUAL_OFFLINE}）：只供历史单的详情、取消与退货归还读取（ADR-072）。
 * 宿主不再写 {@code ord_manual_service_admission}。
 */
public interface HistoricalManualReceiptMapper extends TradeTableMapper<OrdManualServiceAdmission> {
    /** 含已删、重复的行：退货按原单归还时不能悄悄退回零售旧口径。 */
    @Select("SELECT * FROM ord_manual_service_admission WHERE tenant_no='MAIN' AND order_no=#{order} ORDER BY id")
    List<OrdManualServiceAdmission> stockReturnOriginal(@Param("order") String order);

    /** 建单时记过原始占用的单，不能因为换了配置就去猜它的归属。 */
    @Select("SELECT COUNT(*) FROM ord_create_intent WHERE tenant_no='MAIN' AND pay_no=#{order}"
            + " AND reservation_operation_no IS NOT NULL")
    int trackedStockReturnIntent(@Param("order") String order);

    @Select("SELECT * FROM ord_pay_group WHERE tenant_no='MAIN' AND pay_group_no=#{order} AND deleted=0 FOR UPDATE")
    OrdOrder lockParent(@Param("order") String order);

    @Select("SELECT * FROM ord_store_order WHERE tenant_no='MAIN' AND pay_group_no=#{order} AND deleted=0"
            + " ORDER BY store_order_no FOR UPDATE")
    List<OrdSubOrder> lockChildren(@Param("order") String order);
}
