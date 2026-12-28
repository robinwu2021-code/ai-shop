package ai.neargo.shop.food.mapper;

import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

public interface FoodProductionEvidenceMapper {
    @Select(
            "SELECT source_component_ref FROM fnb_order_component WHERE entity_no=#{entity} AND"
                    + " food_line_no=#{line} AND component_no=#{component} AND deleted=0")
    String componentReference(
            @Param("entity") String entity,
            @Param("line") String line,
            @Param("component") String component);

    record Reference(String componentNo, String foodLineNo, String sourceComponentRef) { }

    @Select("<script>SELECT component_no,food_line_no,source_component_ref FROM fnb_order_component"
            + " WHERE tenant_no='MAIN' AND entity_no=#{entity} AND deleted=0 AND component_no IN"
            + " <foreach collection='components' item='c' open='(' separator=',' close=')'>#{c}</foreach></script>")
    List<Reference> componentReferences(@Param("entity") String entity,
            @Param("components") Collection<String> numbers);
}
