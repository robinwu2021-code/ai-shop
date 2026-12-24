package ai.neargo.shop.beauty.dto;

/**
 * 可约项目清单的一行：一个规格一行。
 *
 * @param spec        规格名，没有规格时为空
 * @param priceMinor  门店现价（最小货币单位），币种见门店
 * @param durationMin 服务时长（分钟），不含前后准备
 * @param groupKey    售卖目录里的分组，没分组为空
 * @param saleableNow 不在售卖时段内为 {@code false}，照样列出
 */
public record PublicServiceBriefVO(String skuNo, String goodsNo, String title, String spec, String cover,
        long priceMinor, int durationMin, String groupKey, boolean saleableNow) { }
