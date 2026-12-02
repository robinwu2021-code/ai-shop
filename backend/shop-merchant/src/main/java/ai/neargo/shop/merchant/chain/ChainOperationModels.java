package ai.neargo.shop.merchant.chain;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

/**
 * 连锁运营（n_base 四域 WP6）的请求体：门店分组、加盟合约、入连锁邀请。
 *
 * <p>格式约束全部在这里由 Bean Validation 一次校验（Java 规范 §8.1）；跨字段的业务规则（浮动规则配幅度、成员须是连锁成员）
 * 依赖库里的事实或整组内容，由服务判。
 */
public final class ChainOperationModels {

    private ChainOperationModels() {
    }

    /** 编号：与 {@code BizKey} 及存量编号同一字符集 */
    public static final String NO = "^[A-Za-z0-9_-]{1,64}$";

    /**
     * 一个门店分组（PUT 整组覆盖时的一项）。{@code groupNo} 空 = 新建；带了 = 保留并改这一组。
     *
     * @param rule    下发规则：UNIFIED 统一价 / FLOAT 浮动 / PROMOTION_ONLY 只下发活动
     * @param floatBp FLOAT 时的浮动幅度（万分比，可负）；其他规则不带
     */
    public record StoreGroupItem(
            @Pattern(regexp = NO) String groupNo,
            @NotBlank @Size(max = 64) String name,
            @NotNull @Size(max = 1000) List<@NotBlank @Pattern(regexp = NO) String> storeNos,
            @NotNull @Pattern(regexp = "UNIFIED|FLOAT|PROMOTION_ONLY") String rule,
            @Min(-10000) @Max(10000) Integer floatBp) {
    }

    /**
     * 加盟邀请（09 §5.3）：总部对别的集团的门店发起，合约 {@code INVITED}，等门店所在集团的所有人接受。
     *
     * @param feeRule     费用规则，如 {@code {"monthlyFee":…, "revenueShareBp":…}}
     * @param billDay     每月出账日 1–28
     * @param permissions 权限开关，如 {@code {"hqViewMemberDetail":true, "storeKeepLocalPrice":false}}
     */
    public record FranchiseInvite(
            @NotBlank @Pattern(regexp = NO) String storeNo,
            @NotBlank @Pattern(regexp = NO) String franchiseeEntityNo,
            @Size(max = 20) Map<String, Object> feeRule,
            @Min(1) @Max(28) Integer billDay,
            @Size(max = 20) Map<@Pattern(regexp = "^[A-Za-z][A-Za-z0-9]{0,39}$") String, Boolean> permissions) {
    }

    /**
     * 改加盟合约（09 §5.3 {@code PATCH /biz/chain/franchise}）：只改带了的；{@code perm} 与 {@code on} 成对出现，开 / 关一个权限开关。
     */
    public record FranchisePatch(
            @NotBlank @Pattern(regexp = NO) String storeNo,
            @Size(max = 20) Map<String, Object> feeRule,
            @Min(1) @Max(28) Integer billDay,
            @Pattern(regexp = "^[A-Za-z][A-Za-z0-9]{0,39}$") String perm,
            Boolean on) {
    }

    /** 加盟主接受 / 拒绝入连锁邀请 */
    public record InvitationDecision(@NotBlank @Pattern(regexp = NO) String franchiseNo) {
    }
}
