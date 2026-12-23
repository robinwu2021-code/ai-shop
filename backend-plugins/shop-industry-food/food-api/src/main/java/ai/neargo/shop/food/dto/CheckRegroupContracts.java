package ai.neargo.shop.food.dto;

import ai.neargo.shop.food.dto.CheckCollaborationContracts.CheckVersion;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 两桌合并（TDD-餐饮赠菜合并与按份拆 §3.4）。 */
public final class CheckRegroupContracts {
    private CheckRegroupContracts() { }

    /** @param source 并走的那桌，合并后关掉、桌转待清；{@code target} 留下来结帐 */
    public record MergeReq(@NotNull @Valid CheckVersion source, @NotNull @Valid CheckVersion target,
            @NotBlank @Size(max = 64) String reason) { }

    /** @param partySize 合并后留下那桌的人数，两桌相加 */
    public record CheckMergeVO(String operationNo, String sourceCheckNo, String targetCheckNo, long targetVersion,
            int partySize, String status) { }
}
