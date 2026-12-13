package ai.neargo.shop.spi.merchant;

/**
 * 当前操作人的员工号（06 号契约 §6.6）：一律是 {@code mch_account_no} —— 员工是自己的帐号，老板是本主体的 OWNER 帐号。
 * 刷卡操作人、退款申请人、授权单申请人与店长都用它，交易域不必认识商家帐号表。
 */
public interface StaffOperatorPort {

    /**
     * @param merchantNo   当前主体（entity_no）
     * @param principal    会话主体号：老板是用户号，员工是 {@code mch_account_no}
     * @param staffSession 会话是不是员工会话（subjectKind=MCH）
     * @return 员工号；这个人在该主体下没有在职帐号时为空
     */
    String staffNo(String merchantNo, String principal, boolean staffSession);
}
