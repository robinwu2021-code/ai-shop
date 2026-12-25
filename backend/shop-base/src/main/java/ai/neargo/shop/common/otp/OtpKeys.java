package ai.neargo.shop.common.otp;

import ai.neargo.shop.common.codec.Digests;
import ai.neargo.shop.common.otp.service.OtpSendService.Channel;
import java.util.Locale;

public final class OtpKeys {
    private OtpKeys() {}
    public static String normalize(Channel channel, String recipient) {
        return channel == Channel.EMAIL ? recipient.trim().toLowerCase(Locale.ROOT) : recipient;
    }
    /** LOGIN storage and all account hard limits retain their existing keys. */
    public static String recipientKey(Channel channel, String normalized) {
        return channel == Channel.EMAIL ? "email:" + Digests.sha256Hex(normalized) : normalized;
    }
    public static String storageKey(String scene, Channel channel, String normalized, String businessKey) {
        if (OtpScenes.LOGIN.equals(scene)) return recipientKey(channel, normalized);
        return "otp:" + Digests.sha256Hex(scene + "\n" + channel + "\n" + Digests.sha256Hex(normalized)
                + "\n" + Digests.sha256Hex(component(businessKey)));
    }
    public static String action(Channel channel) { return channel == Channel.SMS ? "OTP_SEND" : "EMAIL_OTP_SEND"; }
    public static String captchaScope(String kind, String action, String principal, String scene, String businessKey) {
        if (scene == null || OtpScenes.LOGIN.equals(scene)) return Digests.sha256Hex(kind + ":" + action + ":" + principal);
        return Digests.sha256Hex("v2\n" + kind + "\n" + action + "\n" + scene + "\n" + Digests.sha256Hex(principal)
                + "\n" + Digests.sha256Hex(component(businessKey)));
    }
    private static String component(String value) { return value == null ? "" : value; }
}
