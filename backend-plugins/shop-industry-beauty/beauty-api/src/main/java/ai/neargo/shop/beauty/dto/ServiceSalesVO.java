package ai.neargo.shop.beauty.dto;

import ai.neargo.shop.spi.product.StoreSalesCatalogPort.SalesMode;
import ai.neargo.shop.spi.product.StoreSalesCatalogPort.Window;
import java.time.Instant;
import java.util.List;

/**
 * 售卖时段。能不能约看到店时间（{@link #saleableAt}），不看 {@code saleableNow}：那只是此刻在不在时段内，给人看的。
 */
public record ServiceSalesVO(String catalogVersionNo, String groupKey, int position, String timezone,
                             SalesMode salesMode, List<Window> windows, boolean saleableNow) {
    public ServiceSalesVO { windows = List.copyOf(windows); }

    /** 这一刻在不在售卖时段内；没设时段的随时都在。 */
    public boolean saleableAt(Instant at) {
        return windows.isEmpty() || windows.stream().anyMatch(window -> window.includes(at, timezone));
    }
}
