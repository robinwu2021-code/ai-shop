package ai.neargo.shop.invoice.service.impl;

import ai.neargo.secret.api.SecretNamespace;
import ai.neargo.secret.api.SecretRef;
import ai.neargo.secret.api.SecretVault;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.invoice.entity.IvcRegimeProfile;
import ai.neargo.shop.invoice.gateway.InvoiceGateway.ProviderAccount;
import ai.neargo.shop.invoice.regime.tw.TwQrCipher;
import java.util.HexFormat;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * 主体在供应商的账号（三元含义见 {@code InvoiceGateway.ProviderAccount}）与台湾发票 QR 金钥。
 *
 * <p><b>B10（2026-12-07）起凭据明文存在业务表</b>：{@code provider_user}、{@code provider_password}、{@code qr_aes_key}
 * （税制行与通道账户各一份，n_service V7）。写入一律写明文列并清空旧引用；读取明文列优先，明文列为空才回落到旧的
 * secret 引用（{@code provider_secret_ref} / {@code qr_key_ref}，JSON 键 user / password），给还没重填凭据的环境用。
 *
 * <p>明文列是真实生产凭据：不要打日志、不要放进返回给前端的视图、不要写进审计。
 */
@Component
public class InvoiceProviderAccounts {

    private final ObjectProvider<SecretVault> vault;
    private final ObjectMapper json;

    public InvoiceProviderAccounts(ObjectProvider<SecretVault> vault, ObjectMapper json) {
        this.vault = vault;
        this.json = json;
    }

    /** QR 金钥落库的写法：16 字节 → 32 位大写十六进制。 */
    static String qrKeyText(byte[] key) {
        return key == null ? null : HexFormat.of().withUpperCase().formatHex(key);
    }

    /** 视图用：账号密码配过没有（明文列或旧引用任一）。不回传任何凭据内容。 */
    static boolean accountConfigured(IvcRegimeProfile p) {
        return p.getProviderUser() != null || p.getProviderSecretRef() != null;
    }

    /** 视图用：QR 金钥配过没有（明文列或旧引用任一）。 */
    static boolean qrKeyConfigured(IvcRegimeProfile p) {
        return p.getQrAesKey() != null || p.getQrKeyRef() != null;
    }

    /** 代号与账号都配过才算有账号；缺一项回空，由调用方决定是拒绝还是记一次失败。 */
    public Optional<ProviderAccount> of(IvcRegimeProfile profile) {
        if (profile == null || profile.getProviderAccountCode() == null) return Optional.empty();
        if (profile.getProviderUser() != null)
            return Optional.of(new ProviderAccount(profile.getProviderAccountCode(), profile.getProviderUser(),
                    profile.getProviderPassword() == null ? "" : profile.getProviderPassword()));
        if (profile.getProviderSecretRef() == null) return Optional.empty();
        var node = json.readTree(vault().open(SecretNamespace.PLATFORM, new SecretRef(profile.getProviderSecretRef())));
        return Optional.of(new ProviderAccount(profile.getProviderAccountCode(), node.path("user").asText(),
                node.path("password").asText()));
    }

    /** QR 金钥（16 字节）；没配过回 null。明文列格式不对按没配处理，不回落到旧引用。 */
    public byte[] qrKey(IvcRegimeProfile profile) {
        if (profile == null) return null;
        if (profile.getQrAesKey() != null) return TwQrCipher.parseKey(profile.getQrAesKey());
        if (profile.getQrKeyRef() == null) return null;
        return vault().open(SecretNamespace.PLATFORM, new SecretRef(profile.getQrKeyRef()));
    }

    private SecretVault vault() {
        var v = vault.getIfAvailable();
        if (v == null) throw BizException.of(ErrorCode.INVOICE_KEY_UNAVAILABLE);
        return v;
    }
}
