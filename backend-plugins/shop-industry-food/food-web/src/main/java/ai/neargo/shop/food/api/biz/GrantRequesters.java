package ai.neargo.shop.food.api.biz;

import ai.neargo.auth.store.SubjectKind;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.merchant.StaffOperatorPort;
import java.util.function.Supplier;

/** 带店长授权单的人是哪位员工：授权单按员工号签，核销时要对得上 */
final class GrantRequesters {
    private GrantRequesters() { }

    /** 查不到时回空，由用到的地方拒 */
    static String staffNoOrNull(BizContext context, Supplier<StaffOperatorPort> operators) {
        var user = SecurityUtils.requireUser();
        var port = operators.get();
        return port == null ? null
                : port.staffNo(context.merchantNo(), user.userNo(), user.subjectKind() == SubjectKind.MCH);
    }

    static String staffNo(BizContext context, Supplier<StaffOperatorPort> operators) {
        if (operators.get() == null) throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
        String staffNo = staffNoOrNull(context, operators);
        if (staffNo == null) throw BizException.of(ErrorCode.FORBIDDEN);
        return staffNo;
    }
}
