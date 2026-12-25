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
     * @param totalCount   一共最多卖几张；空 = 不限。不能低于已卖出加未付款占住的
     * @param perUserLimit 每人最多买几张；空 = 不限。不能低于已经有人买到的张数
     */
    public record TimesCardSaveCmd(@NotBlank @Size(max = 100) String title, @NotBlank @Size(max = 32) String skuNo,
                                   @NotNull @Min(1) @Max(999) Integer units,
                                   @NotNull @Pattern(regexp = "RELATIVE|ABSOLUTE") String validityMode,
                                   @Min(1) @Max(3650) Integer validDays, Long startAt, Long endAt,
                                   @Size(max = 200) List<@NotBlank String> storeNos,
                                   @Size(max = 200) List<@NotBlank String> goodsNos,
                                   @Min(0) Integer totalCount, @Min(1) Integer perUserLimit,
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
     * @param soldCount   一共发出过几张，占总量上限；退款收回的也算
     * @param heldCount   下了单还没付款、占着名额的张数
     * @param usedUnits   一共用掉几次，已退回的不算
     */
    public record TimesCardVO(String cardNo, String title, String skuNo, String saleGoodsNo, Long priceAmount,
                              String currency, int units, String validityMode, Integer validDays, Long startAt,
                              Long endAt, List<String> storeNos, List<String> goodsNos, Integer totalCount,
                              Integer perUserLimit, String remark, String status, long soldCount, long heldCount,
                              long usedUnits, String documentNo) {
    }

    /**
     * 付清了却没发出去的次卡，一个订单行一条。
     *
     * @param cardNo   该发哪种次卡；没绑次卡定义的为空
     * @param title    次卡名；没绑次卡定义的为商品名
     * @param quantity 该发几张，已退的不算
     * @param status   EXCEPTION 没发出去 / COMMITTED 已补发 / ABORTED 已退款，不用再发
     * @param failedAt 第一次没发出去的时间，毫秒
     * @param triedAt  最近一次尝试的时间，毫秒
     */
    public record TimesCardIssueFailureVO(String issueNo, String storeOrderNo, String storeNo, String skuNo,
                                          String cardNo, String title, int quantity, TimesCardIssueReason reason,
                                          String status, long failedAt, long triedAt) {
    }
}
