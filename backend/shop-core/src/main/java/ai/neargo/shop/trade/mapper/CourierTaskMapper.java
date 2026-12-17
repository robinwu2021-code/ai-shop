package ai.neargo.shop.trade.mapper;

import ai.neargo.shop.common.config.TradeSqlMapper;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

public interface CourierTaskMapper extends TradeSqlMapper {
    String OWN = """
            FROM ord_fulfillment f JOIN ord_store_order o ON o.tenant_no=f.tenant_no
              AND o.entity_no=f.entity_no AND o.store_no=f.store_no AND o.store_order_no=f.store_order_no
            WHERE f.tenant_no='MAIN' AND f.entity_no=#{entity} AND f.store_no=#{store}
              AND f.deleted=0 AND o.deleted=0 AND f.source_system='SELF' AND f.source_type='SUB_ORDER'
              AND f.fulfillment_kind='SELF_DELIVERY' AND f.status='DOING' AND f.delivered_at IS NULL
              AND f.rider_ref=CONCAT('MCH_ACTOR:',#{actor})
              AND o.fulfillment IN ('MERCHANT_DELIVERY','SELF_DELIVERY')
              AND o.status IN ('WAIT_FULFILL','FULFILLING')
            """;

    @Select("SELECT f.store_order_no " + OWN + " ORDER BY f.id LIMIT 100")
    List<String> assigned(@Param("entity") String entity, @Param("store") String store, @Param("actor") String actor);

    @Select("SELECT f.id " + OWN + " AND f.store_order_no=#{number} FOR UPDATE")
    Long lockAssigned(@Param("entity") String entity, @Param("store") String store,
            @Param("actor") String actor, @Param("number") String number);

    @Update("""
            UPDATE ord_fulfillment SET status='DELIVERED',stage='DELIVERED',delivered_at=CURRENT_TIMESTAMP,
                version=version+1,updated_by=#{actor},updated_at=CURRENT_TIMESTAMP
            WHERE id=#{id} AND tenant_no='MAIN' AND entity_no=#{entity} AND store_no=#{store}
              AND deleted=0 AND status='DOING' AND rider_ref=CONCAT('MCH_ACTOR:',#{actor})
            """)
    int finish(@Param("id") Long id, @Param("entity") String entity,
            @Param("store") String store, @Param("actor") String actor);
}
