package ai.neargo.shop.product.mapper;

import ai.neargo.shop.common.config.ProductTableMapper;
import ai.neargo.shop.store.entity.PrdFulfillmentRequirement;
import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** 工位路由：版本号取自含已删除行的最大值，逻辑删除过滤会让版本倒退，所以手写。 */
public interface StationRouteSqlMapper extends ProductTableMapper<PrdFulfillmentRequirement> {
    String OF_SKU = "SELECT * FROM prd_fulfillment_requirement WHERE tenant_no='MAIN' AND entity_no=#{entity} "
            + "AND store_no=#{store} AND sku_no=#{sku} AND requirement_type='STATION' ORDER BY id";

    @Select(OF_SKU)
    List<PrdFulfillmentRequirement> ofSku(@Param("entity") String entity, @Param("store") String store,
            @Param("sku") String sku);

    @Select(OF_SKU + " FOR UPDATE")
    List<PrdFulfillmentRequirement> lockOfSku(@Param("entity") String entity, @Param("store") String store,
            @Param("sku") String sku);

    @Select("<script>SELECT * FROM prd_fulfillment_requirement WHERE goods_no IN "
            + "<foreach collection='goods' item='g' open='(' separator=',' close=')'>#{g}</foreach> "
            + "AND tenant_no='MAIN' AND entity_no=#{entity} AND store_no=#{store} AND requirement_type='STATION' "
            + "ORDER BY id</script>")
    List<PrdFulfillmentRequirement> ofGoods(@Param("entity") String entity, @Param("store") String store,
            @Param("goods") Collection<String> goods);

    @Select("SELECT * FROM prd_fulfillment_requirement WHERE tenant_no='MAIN' AND entity_no=#{entity} "
            + "AND store_no=#{store} AND station_no=#{station} AND requirement_type='STATION' AND deleted=0 "
            + "ORDER BY sku_no,task_role")
    List<PrdFulfillmentRequirement> ofStation(@Param("entity") String entity, @Param("store") String store,
            @Param("station") String station);

    @Update("UPDATE prd_fulfillment_requirement SET revision_no=#{revision},deleted=#{deleted},version=version+1 "
            + "WHERE id=#{id}")
    int retain(@Param("id") Long id, @Param("revision") int revision, @Param("deleted") int deleted);
}
