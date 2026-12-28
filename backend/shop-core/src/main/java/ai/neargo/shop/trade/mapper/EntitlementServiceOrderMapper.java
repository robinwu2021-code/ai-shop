package ai.neargo.shop.trade.mapper;

import ai.neargo.shop.common.config.TradeTableMapper;
import ai.neargo.shop.trade.entitlement.entity.OrdEntServiceOrder;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

public interface EntitlementServiceOrderMapper extends TradeTableMapper<OrdEntServiceOrder> {
    @Select("SELECT * FROM ord_ent_service_order WHERE tenant_no=#{tenant} AND service_order_no=#{no} AND deleted=0")
    @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
    OrdEntServiceOrder find(@Param("tenant") String tenant, @Param("no") String no);
    @Select("SELECT * FROM ord_ent_service_order WHERE tenant_no=#{tenant} AND operation_no=#{no} AND deleted=0")
    @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
    OrdEntServiceOrder findOperation(@Param("tenant") String tenant, @Param("no") String no);
    @Select("SELECT * FROM ord_ent_service_order WHERE tenant_no=#{tenant} AND service_order_no=#{no} "
            + "AND deleted=0 FOR UPDATE")
    OrdEntServiceOrder lock(@Param("tenant") String tenant, @Param("no") String no);
}
