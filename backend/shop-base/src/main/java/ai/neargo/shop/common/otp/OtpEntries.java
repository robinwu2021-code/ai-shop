package ai.neargo.shop.common.otp;

/** Trusted server entry codes; never copied from a public request body. */
public final class OtpEntries {
    public static final String BIZ_LOGIN = "BIZ_LOGIN";
    public static final String LEGACY_AUTH = "LEGACY_AUTH";
    /** C 端没登录时发登录验证码（/mp/user/login-otp/send）。 */
    public static final String MP_LOGIN = "MP_LOGIN";
    public static final String INVOICE_ARTIFACT = "INVOICE_ARTIFACT";
    public static final String POS_PIN_RECOVERY = "POS_PIN_RECOVERY";
    /** B 端首次登录与忘记密码（/biz/auth/password/reset/*）。 */
    public static final String BIZ_PASSWORD_RESET = "BIZ_PASSWORD_RESET";
    private OtpEntries() {}
}
