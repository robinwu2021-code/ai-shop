package ai.neargo.shop.promotion.dto;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

/** 次卡定义的入参与返回。 */
public final class TimesCardModels {

    private TimesCardModels() {
    }

    /**
     * @param skuNo        卖它的规格，售价就是规格的价格；所属商品类型必须是 CARD
     * @param validityMode RELATIVE 付款后 {@code validDays} 天 / ABSOLUTE 从 {@code startAt} 到 {@code endAt}（毫秒）
     * @param storeNos     只能在这几家店用；空 = 全部
     * @param goodsNos     只能用在这几个商品上；空 = 全部
     */
    public record TimesCardSaveCmd(@NotBlank @Size(max = 100) String title, @NotBlank @Size(max = 32) String skuNo,
                                   @NotNull @Min(1) @Max(999) Integer units,
                                   @NotNull @Pattern(regexp = "RELATIVE|ABSOLUTE") String validityMode,
                                   @Min(1) @Max(3650) Integer validDays, Long startAt, Long endAt,
                                   @Size(max = 200) List<@NotBlank String> storeNos,
                                   @Size(max = 200) List<@NotBlank String> goodsNos,
                                   @Size(max = 200) String remark) {
        public TimesCardSaveCmd {
            storeNos = storeNos == null ? List.of() : storeNos.stream().distinct().toList();
            goodsNos = goodsNos == null ? List.of() : goodsNos.stream().distinct().toList();
        }

        @AssertTrue
        public boolean isValidityComplete() {
            return "RELATIVE".equals(validityMode) ? validDays != null
                    : startAt != null && endAt != null && startAt < endAt;
        }
    }

    /**
     * @param priceAmount 规格现在的价格，分；规格已下架或删除时为空
     * @param status      ACTIVE 在售 / PAUSED 停售 / ENDED 已结束
     * @param soldCount   卖出的张数，已收回的不算
     * @param usedUnits   一共用掉几次，已退回的不算
     */
    public record TimesCardVO(String cardNo, String title, String skuNo, String saleGoodsNo, Long priceAmount,
                              String currency, int units, String validityMode, Integer validDays, Long startAt,
                              Long endAt, List<String> storeNos, List<String> goodsNos, String remark, String status,
                              long soldCount, long usedUnits, String documentNo) {
    }
}
