package ai.neargo.shop.common;

/**
 * 脱敏按用途分四类，各有一个开关；<b>默认值只写在这里</b>。
 * 密钥、机器人地址这类凭证不归它管，一律遮。
 */
public enum MaskScope {

    /** 已登录、有权限的人看到的界面与接口返回，以及小票。 */
    DISPLAY("display", false),
    /** 日志、审计文案、帐号变更记录、通知发送记录。 */
    LOG("log", true),
    /** 写进库的已遮列（结算帐号、收款帐号等）。关掉 = 完整帐号明文入库。 */
    STORED("stored", true),
    /** 看的人没有通过登录或权限判断：二次验证与找回的提示、免登录链接、群消息。 */
    UNVERIFIED("unverified", true);

    private final String property;
    private final boolean maskedByDefault;

    MaskScope(String key, boolean maskedByDefault) {
        this.property = "shop.privacy.mask." + key;
        this.maskedByDefault = maskedByDefault;
    }

    public String property() {
        return property;
    }

    public boolean maskedByDefault() {
        return maskedByDefault;
    }
}
