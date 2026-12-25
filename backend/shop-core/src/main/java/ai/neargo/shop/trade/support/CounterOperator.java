package ai.neargo.shop.trade.support;

import ai.neargo.auth.store.SubjectKind;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.spi.merchant.StaffOperatorPort;
import org.springframework.stereotype.Component;

/**
 * 柜台上「这件事是谁做的」只在这里取：开班、收现金、退现金、挂单、建单都记同一个号，班次才归得到一起。
 *
 * <p>记的是员工号（{@code mch_account_no}，06 号契约 §6.6）。员工会话的主体号就是它；店主会话的主体号是登录号，
 * 直接用 {@link SecurityUtils#currentUserNo()} 会让店主的收款与退款记成两个人（零售核心链路验证 D25）。
 * 在这个主体下没有在职帐号的人退回主体号：他能开班、能收款，但退款那边要求有员工号，会被拒绝。
 */
@Component
public class CounterOperator {
    private final StaffOperatorPort staff;

    public CounterOperator(StaffOperatorPort staff) {
        this.staff = staff;
    }

    /** 当前登录的人在所选主体下的操作人号；没登录直接 401。 */
    public String currentNo() {
        return of(BizContext.requireMerchantNo(), SecurityUtils.requireUser());
    }

    /** 同上，主体由调用方给；没有登录的人（系统触发）时为空。 */
    public String currentNoOrNull(String merchantNo) {
        return SecurityUtils.currentUser().map(user -> of(merchantNo, user)).orElse(null);
    }

    /** 是不是当前这个人：出码、付款链接在 near-pay 记的是登录号，其余记员工号，两个都算本人。 */
    public boolean isCurrent(String operatorNo) {
        return operatorNo.equals(currentNo()) || operatorNo.equals(SecurityUtils.currentUserNo());
    }

    private String of(String merchantNo, LoginUser user) {
        String staffNo = staff.staffNo(merchantNo, user.userNo(), user.subjectKind() == SubjectKind.MCH);
        return staffNo == null || staffNo.isBlank() ? user.userNo() : staffNo;
    }
}
