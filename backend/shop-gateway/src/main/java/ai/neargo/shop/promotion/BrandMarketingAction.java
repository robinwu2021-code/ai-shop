package ai.neargo.shop.promotion;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import java.util.Arrays;

/**
 * 品牌营销的写动作，一个动作一个地址。{@link #code()} 落在命令回执里，改了旧回执就查不到；
 * {@link #permission()} 判在品牌上，对账单的三个动作判在费用主体上。
 */
public enum BrandMarketingAction {
    SAVE_ACTIVITY("saveActivity", Kind.ACTIVITY, "promotion.activity.manage"),
    PUBLISH_ACTIVITY("publishActivity", Kind.ACTIVITY, "promotion.activity.publish"),
    PAUSE_ACTIVITY("pauseActivity", Kind.ACTIVITY, "promotion.activity.manage"),
    SAVE_COUPON("saveCoupon", Kind.COUPON, "promotion.coupon.manage"),
    PUBLISH_COUPON("publishCoupon", Kind.COUPON, "promotion.coupon.manage"),
    PAUSE_COUPON("pauseCoupon", Kind.COUPON, "promotion.coupon.manage"),
    PREVIEW_AUDIENCE("previewAudience", Kind.COUPON, "promotion.coupon.issue"),
    ISSUE_COUPON("issueCoupon", Kind.COUPON, "promotion.coupon.issue"),
    SAVE_RULE("saveRule", Kind.RULE, "promotion.cost.rule.manage"),
    PUBLISH_RULE("publishRule", Kind.RULE, "promotion.cost.rule.manage"),
    GENERATE_STATEMENT("generateStatement", Kind.STATEMENT, "promotion.cost.authorize"),
    CONFIRM_STATEMENT("confirmStatement", Kind.STATEMENT, "promotion.cost.confirm"),
    VOID_STATEMENT("voidStatement", Kind.STATEMENT, "promotion.cost.confirm");

    private enum Kind { ACTIVITY, COUPON, RULE, STATEMENT }

    private final String code;
    private final Kind kind;
    private final String permission;

    BrandMarketingAction(String code, Kind kind, String permission) {
        this.code = code;
        this.kind = kind;
        this.permission = permission;
    }

    public static BrandMarketingAction of(String code) {
        return Arrays.stream(values()).filter(action -> action.code.equals(code)).findFirst()
                .orElseThrow(() -> BizException.of(ErrorCode.BAD_REQUEST));
    }

    public String code() {
        return code;
    }

    public String permission() {
        return permission;
    }

    public boolean activity() {
        return kind == Kind.ACTIVITY;
    }

    public boolean coupon() {
        return kind == Kind.COUPON;
    }

    public boolean statement() {
        return kind == Kind.STATEMENT;
    }
}
