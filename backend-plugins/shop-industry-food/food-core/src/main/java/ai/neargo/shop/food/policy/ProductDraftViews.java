package ai.neargo.shop.food.policy;

import ai.neargo.shop.food.dto.BundleChoiceInput;
import ai.neargo.shop.food.dto.BundleConfigVO;
import ai.neargo.shop.food.dto.BundleGroupInput;
import ai.neargo.shop.food.dto.ModifierConfigVO;
import ai.neargo.shop.spi.product.industry.BundlePort;
import ai.neargo.shop.spi.product.industry.ModifierPort;
import java.util.List;

/** 商品模块给的套餐、加料草稿，换成餐饮对外的样子；编辑与发布共用。 */
public final class ProductDraftViews {
    private ProductDraftViews() { }

    public static List<BundleGroupInput> groups(BundlePort.Definition definition) {
        return definition.groups().stream().map(g -> new BundleGroupInput(g.groupNo(), g.name(), g.minQty(),
                g.maxQty(), g.baseSkuNo(), g.sortNo())).toList();
    }

    public static List<BundleChoiceInput> choices(BundlePort.Definition definition) {
        return definition.choices().stream().map(c -> new BundleChoiceInput(c.choiceNo(), c.groupNo(), c.skuNo(),
                c.unitsPerPick(), c.priceMode(), c.defaultQty(), c.minQty(), c.maxQty(), c.sortNo())).toList();
    }

    public static BundleConfigVO bundle(BundlePort.Head head, List<BundleGroupInput> groups,
            List<BundleChoiceInput> choices) {
        return new BundleConfigVO(head.skuNo(), head.version(), head.status(), new BundleConfigVO.Data(
                head.configVersion(), head.publishedRevisionNo(), groups, choices));
    }

    public static ModifierConfigVO modifier(ModifierPort.Modifier row, List<ModifierPort.Member> members) {
        return new ModifierConfigVO(row.modifierNo(), row.kind(), row.version(), row.status(),
                new ModifierConfigVO.Data(row.name(), row.salesSkuNo(), row.publishedRevisionNo(),
                        members.stream().map(m -> new ModifierConfigVO.Component(m.componentNo(), m.memberNo(),
                                m.quantity())).toList(), row.inventoryMode()));
    }
}
