package ai.neargo.shop.beauty.config;

import javax.sql.DataSource;

/**
 * 启动核对（TDD-美业域迁移新库第 15 项、TDD-美业清理旧库链接与旧代码 AC3）：美业只连行业库
 * （预约、资源、工单都在 {@code n_industry}，TDD-美业预约收口行业库 B3）。每个 Mapper 的实体按全部列查一次，
 * 缺表或缺列拒绝启动；由 {@link BeautyIndustrySchemaCheck} 执行。交易事实一律经宿主端口产生，美业不再要求交易数据源（清单 M1）。
 */
public final class BeautySchemaCheck {

    private BeautySchemaCheck() {}

    public static void verify(DataSource industry) {
        BeautyIndustrySchemaCheck.verify(industry);
    }
}
