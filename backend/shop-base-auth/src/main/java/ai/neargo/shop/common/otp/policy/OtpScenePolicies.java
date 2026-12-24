package ai.neargo.shop.common.otp.policy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.otp.OtpEntries;
import ai.neargo.shop.common.otp.OtpScenes;
import ai.neargo.shop.common.otp.OtpScenePolicy;
import ai.neargo.shop.common.otp.OtpScenePolicy.CaptchaMode;
import ai.neargo.shop.common.otp.service.OtpSendService.Channel;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Startup snapshot, never queries config on the request path. */
public final class OtpScenePolicies {
    private final Map<String, OtpScenePolicy> policies;
    private final Map<String, Set<String>> entries;
    private final boolean captchaEnabled;
    public OtpScenePolicies(OtpSettings settings, boolean captchaEnabled) {
        this.captchaEnabled = captchaEnabled;
        if (!OtpScenes.ALL.containsAll(settings.getScenes().keySet()))
            throw new IllegalArgumentException("Unknown configured OTP scene");
        var rules = new HashMap<String, OtpScenePolicy>();
        var callers = new HashMap<String, Set<String>>();
        for (String scene : OtpScenes.ALL) {
            boolean login = OtpScenes.LOGIN.equals(scene);
            boolean pickup = OtpScenes.ORDER_PICKUP_CONFIRM.equals(scene);
            boolean invoice = OtpScenes.INVOICE_ARTIFACT_ACCESS.equals(scene);
            boolean pin = OtpScenes.POS_PIN_RECOVERY.equals(scene);
            boolean reset = OtpScenes.PASSWORD_RESET.equals(scene);
            var override = settings.getScenes().getOrDefault(scene, new OtpSettings.Scene());
            Set<Channel> allowed = switch (scene) {
                case OtpScenes.PHONE_CHANGE, OtpScenes.ORDER_PICKUP_CONFIRM -> Set.of(Channel.SMS);
                case OtpScenes.EMAIL_CHANGE, OtpScenes.INVOICE_ARTIFACT_ACCESS -> Set.of(Channel.EMAIL);
                default -> Set.of(Channel.SMS, Channel.EMAIL);
            };
            // Every SMS / email send shows the slider only past the per-recipient or platform threshold.
            var mode = override.getCaptchaMode() != null ? override.getCaptchaMode() : CaptchaMode.ADAPTIVE;
            var validity = Map.of(Channel.SMS, Duration.ofSeconds(override.getSmsTtlSeconds() == null ? 300 : override.getSmsTtlSeconds()),
                    Channel.EMAIL, Duration.ofSeconds(override.getEmailTtlSeconds() == null ? (login || OtpScenes.EMAIL_CHANGE.equals(scene) ? 600 : 300) : override.getEmailTtlSeconds()));
            rules.put(scene, new OtpScenePolicy(scene, override.getEnabled() == null ? login || invoice || pin || reset : override.getEnabled(),
                    override.getChannels() == null ? allowed : override.getChannels(), validity, mode,
                    override.getAccountHourly() == null ? (pickup ? 1 : settings.getAccountHourly()) : override.getAccountHourly(),
                    override.getAccountDaily() == null ? (pickup ? 3 : settings.getAccountDaily()) : override.getAccountDaily(), pickup || invoice || pin));
            callers.put(scene, override.getEntries() == null ? (login ? Set.of(OtpEntries.BIZ_LOGIN, OtpEntries.LEGACY_AUTH, OtpEntries.MP_LOGIN)
                            : invoice ? Set.of(OtpEntries.INVOICE_ARTIFACT) : pin ? Set.of(OtpEntries.POS_PIN_RECOVERY)
                            : reset ? Set.of(OtpEntries.BIZ_PASSWORD_RESET) : Set.of())
                    : Set.copyOf(override.getEntries()));
        }
        policies = Map.copyOf(rules); entries = Map.copyOf(callers);
    }
    public OtpScenePolicy require(String scene, Channel channel, String entryCode, String businessKey) {
        var rule = policies.get(scene);
        if (rule == null || !rule.enabled() || !rule.channels().contains(channel)
                || !entries.get(scene).contains(entryCode)
                || (rule.businessKeyRequired() && (businessKey == null || businessKey.isBlank()))
                || (OtpScenes.LOGIN.equals(scene) && businessKey != null && !businessKey.isBlank()))
            throw BizException.of(ErrorCode.BAD_REQUEST);
        return rule;
    }
    public void requireChallenge(String scene, Channel channel, String businessKey) {
        var rule = policies.get(scene);
        if (rule == null || !rule.enabled() || !rule.channels().contains(channel)
                || (rule.businessKeyRequired() && (businessKey == null || businessKey.isBlank()))
                || (OtpScenes.LOGIN.equals(scene) && businessKey != null && !businessKey.isBlank()))
            throw BizException.of(ErrorCode.BAD_REQUEST);
    }
    public CaptchaMode mode(OtpScenePolicy rule, String entryCode) {
        if (!captchaEnabled || (OtpScenes.LOGIN.equals(rule.scene())
                    && Set.of(OtpEntries.LEGACY_AUTH, OtpEntries.MP_LOGIN).contains(entryCode))
                || (OtpScenes.INVOICE_ARTIFACT_ACCESS.equals(rule.scene()) && OtpEntries.INVOICE_ARTIFACT.equals(entryCode))
                || (OtpScenes.POS_PIN_RECOVERY.equals(rule.scene()) && OtpEntries.POS_PIN_RECOVERY.equals(entryCode)))
            return CaptchaMode.RATE_ONLY;
        return rule.captchaMode();
    }
}
