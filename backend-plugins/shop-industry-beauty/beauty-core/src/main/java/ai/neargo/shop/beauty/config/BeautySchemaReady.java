package ai.neargo.shop.beauty.config;

/**
 * 美业用到的表已在行业库上核对过（{@link BeautySchemaCheck}）。取值：美业迁移已到的版本
 * （{@link BeautySchemaCheck#LATEST}，有 {@code bty_flyway_history} 时），或 {@link #DESIGN}（库没有美业迁移历史，
 * 只按实体全部列核对通过）。
 */
public record BeautySchemaReady(String version) {
    /** 没有美业迁移历史、按设计与实体列核对通过。 */
    public static final String DESIGN = "design";

    public BeautySchemaReady {
        if (!DESIGN.equals(version) && !BeautySchemaCheck.LATEST.equals(version)) {
            throw new IllegalArgumentException("Beauty tables must be checked against the design on their handles");
        }
    }
}
