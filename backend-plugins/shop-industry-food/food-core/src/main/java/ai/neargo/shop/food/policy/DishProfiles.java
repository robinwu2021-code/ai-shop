package ai.neargo.shop.food.policy;

import ai.neargo.shop.food.dto.DishPresentation;
import ai.neargo.shop.food.dto.DishVO;
import ai.neargo.shop.food.dto.MeasurementPolicy;
import ai.neargo.shop.spi.product.industry.IndustryGoodsPort;
import java.util.List;
import tools.jackson.databind.ObjectMapper;

/** 菜品属性存在商品的行业档案里（industry_code=FNB）；标题、价格、库存仍以商品为准。 */
public final class DishProfiles {
    public static final String INDUSTRY = "FNB";

    /** 档案内容的 JSON 形状。 */
    private record Content(String dishKind, Integer prepSeconds, String status, DishPresentation presentation,
            MeasurementPolicy measurementPolicy, Long configVersion) { }

    public record Dish(String entityNo, String goodsNo, String dishKind, Integer prepSeconds, String status,
            DishPresentation presentation, MeasurementPolicy measurement, Long configVersion, long version) {
        public DishVO view() {
            return new DishVO(goodsNo, dishKind, prepSeconds, presentation, measurement, configVersion, version);
        }
    }

    private final IndustryGoodsPort goods;
    private final ObjectMapper json;

    public DishProfiles(IndustryGoodsPort goods, ObjectMapper json) {
        this.goods = goods;
        this.json = json;
    }

    /** 不是菜品时返回 null。 */
    public Dish find(String entity, String goodsNo, boolean lock) {
        var profile = goods.profile(entity, INDUSTRY, goodsNo, lock);
        return profile == null ? null : dish(profile);
    }

    /** 按商品编号升序。 */
    public List<Dish> all(String entity) {
        return goods.profiles(entity, INDUSTRY).stream().map(this::dish).toList();
    }

    public List<String> goodsNos(String entity, boolean includeDeleted) {
        return goods.profiledGoodsNos(entity, INDUSTRY, includeDeleted);
    }

    public boolean create(Dish dish) {
        return goods.createProfile(INDUSTRY, profile(dish));
    }

    public boolean update(Dish dish) {
        return goods.updateProfile(INDUSTRY, profile(dish));
    }

    private IndustryGoodsPort.Profile profile(Dish dish) {
        return new IndustryGoodsPort.Profile(dish.entityNo(), dish.goodsNo(), json.writeValueAsString(
                new Content(dish.dishKind(), dish.prepSeconds(), dish.status(), dish.presentation(),
                        dish.measurement(), dish.configVersion())), dish.version());
    }

    private Dish dish(IndustryGoodsPort.Profile profile) {
        var content = json.readValue(profile.content(), Content.class);
        return new Dish(profile.entityNo(), profile.goodsNo(), content.dishKind(), content.prepSeconds(),
                content.status(), content.presentation(), content.measurementPolicy(), content.configVersion(),
                profile.version());
    }
}
