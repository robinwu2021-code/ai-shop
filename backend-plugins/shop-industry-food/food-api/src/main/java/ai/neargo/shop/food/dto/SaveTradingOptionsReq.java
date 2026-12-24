package ai.neargo.shop.food.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/** 平台给一家店设的交易开关（见 {@link StoreTradingOptions}）；{@code version} 是读到的门店设定版本。 */
public record SaveTradingOptionsReq(
        @NotNull Boolean prepayDineIn,
        @NotNull @Min(1) @Max(1440) Integer prepayDiningMinutes,
        @NotNull Boolean postpayDeferRetailOrder,
        @NotNull @Min(0) Long version) {
}
