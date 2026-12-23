package ai.neargo.shop.food.policy;

import ai.neargo.shop.food.dto.OptionGroupConfigVO;
import ai.neargo.shop.spi.product.industry.OptionSpecPort;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import tools.jackson.databind.ObjectMapper;

/** 选配组连同选项拼成对外形状；菜品详情与选配库共用一份。 */
public final class OptionGroupViews {
    private OptionGroupViews() { }

    /** 顺序跟随传入的组。 */
    public static List<OptionGroupConfigVO> of(OptionSpecPort options, ObjectMapper json, String entity,
            List<OptionSpecPort.Group> groups) {
        if (groups.isEmpty()) return List.of();
        var items = options.items(entity, groups.stream().map(OptionSpecPort.Group::groupNo).toList()).stream()
                .collect(Collectors.groupingBy(OptionSpecPort.Item::groupNo));
        return groups.stream().map(group -> {
            Map<String, Object> rules = json.readValue(group.selectionRules(),
                    json.getTypeFactory().constructMapType(Map.class, String.class, Object.class));
            return new OptionGroupConfigVO(group.groupNo(), "OPTION_GROUP", group.version(), group.status(),
                    new OptionGroupConfigVO.Data(group.name(), group.minQty(), group.maxQty(),
                            group.publishedRevisionNo(), rules,
                            items.getOrDefault(group.groupNo(), List.of()).stream()
                                    .map(OptionGroupViews::item).toList()));
        }).toList();
    }

    private static OptionGroupConfigVO.Item item(OptionSpecPort.Item item) {
        return new OptionGroupConfigVO.Item(item.itemNo(), item.sourceKind(), item.specValueNo(), item.modifierNo(),
                item.minQty(), item.maxQty(), item.defaultQty(), item.sortNo());
    }
}
