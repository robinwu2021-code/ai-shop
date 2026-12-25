package ai.neargo.shop.beauty.dto;

import ai.neargo.shop.spi.product.StoreSalesCatalogPort.Window;
import java.util.List;

/**
 * 可约项目清单的一行：一个规格一行。
 *
 * @param spec        规格名，没有规格时为空
 * @param priceMinor  门店现价（最小货币单位），币种见门店
 * @param durationMin 服务时长（分钟），不含前后准备
 * @param groupKey    售卖目录里的分组，没分组为空
 * @param windows     售卖时段，按到店时间算，时区见 {@code store.catalog.timezone}；空表是随时
 */
public record PublicServiceBriefVO(String skuNo, String goodsNo, String title, String spec, String cover,
        long priceMinor, int durationMin, String groupKey, List<Window> windows) { }
