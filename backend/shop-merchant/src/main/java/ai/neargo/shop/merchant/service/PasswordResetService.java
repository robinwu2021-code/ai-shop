package ai.neargo.shop.merchant.service;

/**
 * 首次登录与忘记密码：手机号或邮箱收码后设密码（06 号契约 §6.1，TDD-POS统一登录与角色权限 S-2）。
 *
 * <p>只设密码，不签发会话 —— 设完回登录页走正常的 {@code PASSWORD} 登录。
 * 能设密码的只有两种人：已经有用户帐号的人（按手机号或邮箱找到），以及被老板邀请、还没有用户帐号的员工
 * （{@code mch_account.login_phone} / {@code login_email} 对得上）。其余号码收得到码也设不了。
 */
public interface PasswordResetService {

    /** 发重设码。限流沿用发码守卫：每号每分钟 1 次、每天 10 次。号码没有帐号时照常计限流、回成功，但不发码（防探测）。 */
    Delivery sendCode(String principal, String channel, String clientIp, String captchaToken);

    /**
     * 验码后设密码，并撤销这个人在买家端与商家端的全部会话（含以员工帐号号为键的员工会话）。
     *
     * @param agreed 第一次登录的员工没有用户帐号，要先建帐号，建帐号要同意条款；已有帐号时忽略
     */
    void reset(String principal, String otp, String newPassword, Boolean agreed, String clientIp);

    /** @param expiresInSeconds 码的有效期；{@code resendAfterSeconds} 多久后可重发 */
    record Delivery(long expiresInSeconds, long resendAfterSeconds) {
    }
}
