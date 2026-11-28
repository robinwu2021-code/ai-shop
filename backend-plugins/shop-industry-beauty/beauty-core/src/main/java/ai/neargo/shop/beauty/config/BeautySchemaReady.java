package ai.neargo.shop.beauty.config;

/**
 * 美业用到的表已在各自句柄所指的库上按实体全部列核对过（{@link BeautySchemaCheck}）。
 * 美业私有迁移已退役（TDD-美业域迁移新库第 15 项），这里不再代表迁移版本。
 */
public record BeautySchemaReady(String version) {
    /** 唯一合法取值：按设计、按句柄核对通过。 */
    public static final String DESIGN = "design";

    public BeautySchemaReady {
        if (!DESIGN.equals(version)) {
            throw new IllegalArgumentException("Beauty tables must be checked against the design on their handles");
        }
    }
}
