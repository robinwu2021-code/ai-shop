package ai.neargo.shop.food.dto;

import ai.neargo.shop.food.dto.CheckCollaborationContracts.CheckVersion;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;

/** 两桌合并、按份拆给别桌（TDD-餐饮赠菜合并与按份拆 §3.4）。 */
public final class CheckRegroupContracts {
    private CheckRegroupContracts() { }

    /** @param source 并走的那桌，合并后关掉、桌转待清；{@code target} 留下来结帐 */
    public record MergeReq(@NotNull @Valid CheckVersion source, @NotNull @Valid CheckVersion target,
            @NotBlank @Size(max = 64) String reason) { }

    /** @param partySize 合并后留下那桌的人数，两桌相加 */
    public record CheckMergeVO(String operationNo, String sourceCheckNo, String targetCheckNo, long targetVersion,
            int partySize, String status) { }

    /** @param source 从哪桌拆；{@code target} 拆给哪桌 */
    public record SplitReq(@NotNull @Valid CheckVersion source, @NotNull @Valid CheckVersion target,
            @NotEmpty @Size(max = 100) List<@NotNull @Valid SplitItem> items,
            @NotBlank @Size(max = 64) String reason) { }

    /** @param portionNo 分过份的可以指明拆哪一份；不带就从没赠的里面拿 */
    public record SplitItem(@NotBlank @Size(max = 64) String foodLineNo, @Size(max = 64) String portionNo,
            @NotNull @Positive @Digits(integer = 9, fraction = 6) BigDecimal qty) { }

    /** @param portions 拆出去的几份，现在都归 {@code targetCheckNo} */
    public record LineSplitVO(String operationNo, String sourceCheckNo, String targetCheckNo, long sourceVersion,
            long targetVersion, List<SplitPortion> portions) { }

    public record SplitPortion(String foodLineNo, String portionNo, String checkNo, BigDecimal qty,
            long amountMinor) { }
}
