package ai.neargo.shop.food.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** 赠菜：赠、撤、查（TDD-餐饮赠菜合并与按份拆 §3.4）。 */
public final class CheckGiftContracts {
    private CheckGiftContracts() { }

    /**
     * @param portionNo 分过份的菜赠哪一份；不传就从这桌没赠的份里拿
     * @param qty       赠几份；不传就是全部
     */
    public record Item(@NotBlank @Size(max = 32) String foodLineNo, @Size(min = 1, max = 32) String portionNo,
            @Positive BigDecimal qty) { }

    /** @param grantNo 自己没有改价权限的店员，带店长当场给的授权单 */
    public record GiftReq(@NotBlank @Size(max = 32) String checkNo, @NotNull @Min(0) Long version,
            @NotNull @Size(min = 1, max = 100) List<@Valid @NotNull Item> items,
            @NotBlank @Size(max = 64) String reason, @Size(min = 1, max = 32) String grantNo) { }

    public record RevokeReq(@NotBlank @Size(max = 32) String checkNo, @NotNull @Min(0) Long version,
            @NotNull @Size(min = 1, max = 100) List<@NotBlank @Size(max = 32) String> giftNos,
            @NotBlank @Size(max = 64) String reason, @Size(min = 1, max = 32) String grantNo) { }

    /** 按预点单查，或按营业日查（含头不含尾，最多 31 天）；二选一 */
    public record ListReq(@Size(min = 1, max = 32) String checkNo, LocalDate from, LocalDate to, @Min(1) Integer page,
            @Min(1) @Max(100) Integer size) { }

    public record GiftResultVO(String operationNo, String checkNo, long checkVersion, List<GiftVO> gifts) {
        public GiftResultVO {
            gifts = List.copyOf(gifts);
        }
    }

    /**
     * @param checkNo    赠的时候在哪张预点单上
     * @param operatorNo 谁赠的；店员由店长当场授权时 {@code approverNo} 是那位店长
     * @param costMinor  库存已经实扣的成本，只在查询时给；没做、没扣、没接库存的没有
     * @param tableNos   赠的那一刻这张预点单坐的桌；只有查询带
     * @param operatorName 姓名只有查询带
     * @param revokeApproverNo 撤销由店长当场授权时是那位店长
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record GiftVO(String giftNo, String checkNo, String batchNo, String foodLineNo, String portionNo,
            String name, BigDecimal qty, long amountMinor, String currency, String reason, String operatorNo,
            String approverNo, Instant giftedAt, String status, String revokedBy, Instant revokedAt,
            String revokeReason, Long costMinor, String costCurrency, List<String> tableNos, String operatorName,
            String approverName, String revokedByName, String revokeApproverNo, String revokeApproverName) {
        public GiftVO {
            tableNos = tableNos == null ? null : List.copyOf(tableNos);
        }

        /** 按员工编号补姓名；查不到的不带 */
        public GiftVO withNames(Map<String, String> names) {
            return new GiftVO(giftNo, checkNo, batchNo, foodLineNo, portionNo, name, qty, amountMinor, currency, reason,
                    operatorNo, approverNo, giftedAt, status, revokedBy, revokedAt, revokeReason, costMinor,
                    costCurrency, tableNos, named(names, operatorNo), named(names, approverNo),
                    named(names, revokedBy), revokeApproverNo, named(names, revokeApproverNo));
        }

        private static String named(Map<String, String> names, String no) {
            return no == null ? null : names.get(no);
        }
    }
}
