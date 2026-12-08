package ai.neargo.shop.invoice.service.impl;

import org.springframework.beans.factory.annotation.Autowired;
import ai.neargo.secret.api.KeyOwner;
import ai.neargo.secret.api.SecretException;
import ai.neargo.secret.api.SecretNamespace;
import ai.neargo.secret.api.SecretRef;
import ai.neargo.secret.api.SecretVault;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.invoice.entity.IvcRegimeProfile;
import ai.neargo.shop.invoice.gateway.InvoiceGateway.ProviderAccount;
import java.util.LinkedHashMap;
import java.util.Optional;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * 发票凭据的唯一出入口：主体在加值中心的账号密码（三元含义见 {@code InvoiceGateway.ProviderAccount}）与台湾发票 QR 金钥。
 * invoice 包里只有本类碰 {@link SecretVault}（ArchitectureTest 守住）。
 *
 * <p><b>存</b>：封进密钥库（ADR-069，命名空间 PLATFORM），业务行只存 blob id。归属是拥有它的那一行业务数据：
 * <table>
 *   <tr><th>业务行</th><th>账号密码</th><th>QR 金钥</th></tr>
 *   <tr><td>{@code ivc_regime_profile}（主体）</td><td>{@value #PROFILE_ACCOUNT}</td><td>{@value #PROFILE_QR}</td></tr>
 *   <tr><td>{@code ivc_channel_account}（通道账户）</td><td>{@value #CHANNEL_ACCOUNT}</td><td>{@value #CHANNEL_QR}</td></tr>
 * </table>
 * 先封存再写业务行（两个库不在一个事务）：业务写失败只多一行没人引用的密文，不回滚。改凭据总是新封一行再换引用。
 *
 * <p><b>取</b>：按期望归属打开（{@link SecretVault#open(KeyOwner, SecretRef)}），引用指错行（换库没迁、手工改库）即拒绝，
 * 报 {@code INVOICE_KEY_UNAVAILABLE}，不会拿别人的金钥去开票。密钥库本身读写失败（库连不上、账号缺权限）也报这个码，
 * 不再是笼统的 10500。业务行没有明文列（版本 B 已删），引用为空就是没配过。
 *
 * <p>将来有门店级凭据时，回落（门店有就用门店的，否则用主体的）也只写在这里（TDD-发票凭据回到密钥库 §1.7）。
 */
@Component
public class InvoiceProviderAccounts {

    private static final Logger log = LoggerFactory.getLogger(InvoiceProviderAccounts.class);

    static final String PROFILE_ACCOUNT = "INVOICE_PROVIDER";
    static final String PROFILE_QR = "INVOICE_QR_KEY";
    static final String CHANNEL_ACCOUNT = "INVOICE_CHANNEL_PROVIDER";
    static final String CHANNEL_QR = "INVOICE_CHANNEL_QR";

    private final ObjectProvider<SecretVault> vault;
    private final ObjectMapper json;

    public InvoiceProviderAccounts(ObjectProvider<SecretVault> vault, ObjectMapper json) {
        this.vault = vault;
        this.json = json;
    }

    /** 视图用：账号密码配过没有。不回传任何凭据内容。 */
    static boolean accountConfigured(IvcRegimeProfile p) {
        return p.getProviderSecretRef() != null;
    }

    /** 视图用：QR 金钥配过没有。 */
    static boolean qrKeyConfigured(IvcRegimeProfile p) {
        return p.getQrKeyRef() != null;
    }

    /** 封存主体（税制行）的账号密码，返回要写进 {@code provider_secret_ref} 的 blob id */
    long sealProfileAccount(long profileId, String user, String password) {
        return sealAccount(new KeyOwner(SecretNamespace.PLATFORM, PROFILE_ACCOUNT, profileId), user, password);
    }

    /** 封存主体的 QR 金钥（16 字节），返回要写进 {@code qr_key_ref} 的 blob id */
    long sealProfileQr(long profileId, byte[] key) {
        return seal(new KeyOwner(SecretNamespace.PLATFORM, PROFILE_QR, profileId), key);
    }

    /** 封存通道账户的账号密码，返回要写进 {@code ivc_channel_account.sec_key_id} 的 blob id */
    long sealChannelAccount(long accountId, String user, String password) {
        return sealAccount(new KeyOwner(SecretNamespace.PLATFORM, CHANNEL_ACCOUNT, accountId), user, password);
    }

    /** 封存通道账户的 QR 金钥，返回要写进 {@code ivc_channel_account.qr_sec_key_id} 的 blob id */
    long sealChannelQr(long accountId, byte[] key) {
        return seal(new KeyOwner(SecretNamespace.PLATFORM, CHANNEL_QR, accountId), key);
    }

    /** 代号与账号都配过才算有账号；缺一项回空，由调用方决定是拒绝还是记一次失败。 */
    public Optional<ProviderAccount> of(IvcRegimeProfile profile) {
        if (profile == null || profile.getProviderAccountCode() == null || profile.getProviderSecretRef() == null)
            return Optional.empty();
        var node = json.readTree(open(owner(profile, false), profile.getProviderSecretRef()));
        return Optional.of(new ProviderAccount(profile.getProviderAccountCode(), node.path("user").asText(),
                node.path("password").asText()));
    }

    /** QR 金钥（16 字节）；没配过回 null。 */
    public byte[] qrKey(IvcRegimeProfile profile) {
        if (profile == null || profile.getQrKeyRef() == null) return null;
        return open(owner(profile, true), profile.getQrKeyRef());
    }

    private long sealAccount(KeyOwner owner, String user, String password) {
        var body = new LinkedHashMap<String, String>();
        body.put("user", user);
        body.put("password", password == null ? "" : password);
        return seal(owner, json.writeValueAsBytes(body));
    }

    private long seal(KeyOwner owner, byte[] plaintext) {
        return guarded("seal", owner, null, () -> vault().seal(owner, plaintext).blobId());
    }

    /** 这份配置的凭据归谁：从通道账户行拼出来的归通道账户，否则归税制行 */
    private static KeyOwner owner(IvcRegimeProfile p, boolean qr) {
        if (p.getChannelAccountId() != null)
            return new KeyOwner(SecretNamespace.PLATFORM, qr ? CHANNEL_QR : CHANNEL_ACCOUNT, p.getChannelAccountId());
        if (p.getId() == null) throw BizException.of(ErrorCode.INVOICE_KEY_UNAVAILABLE);
        return new KeyOwner(SecretNamespace.PLATFORM, qr ? PROFILE_QR : PROFILE_ACCOUNT, p.getId());
    }

    private byte[] open(KeyOwner expected, long blobId) {
        return guarded("open", expected, blobId, () -> vault().open(expected, new SecretRef(blobId)));
    }

    /** 密钥库的拒绝（指错行、缺主密钥、验不过）与库本身的失败（连不上、缺权限）一律报 INVOICE_KEY_UNAVAILABLE */
    private <T> T guarded(String op, KeyOwner owner, Long blobId, Supplier<T> call) {
        try {
            return call.get();
        } catch (SecretException ex) {
            // 只记引用与归属，不记内容：引用指错行（换库没迁）在这里现形
            log.error("INVOICE_KEY_UNAVAILABLE op={} blob={} owner={}#{} reason={}", op, blobId, owner.ownerType(),
                    owner.ownerId(), ex.reason());
            alert(op, owner, "reason=" + ex.reason());
            throw BizException.of(ErrorCode.INVOICE_KEY_UNAVAILABLE);
        } catch (DataAccessException ex) {
            log.error("INVOICE_KEY_UNAVAILABLE op={} blob={} owner={}#{} store={}", op, blobId, owner.ownerType(),
                    owner.ownerId(), ex.getClass().getSimpleName(), ex);
            alert(op, owner, "store=" + ex.getClass().getSimpleName());
            throw BizException.of(ErrorCode.INVOICE_KEY_UNAVAILABLE);
        }
    }

    @Autowired(required = false)
    private InvoiceOpsAlerts alerts;

    private void alert(String op, KeyOwner owner, String detail) {
        if (alerts != null)
            alerts.raise("INVOICE_KEY_UNAVAILABLE", null, "owner=" + owner.ownerType() + "#" + owner.ownerId(),
                    "op=" + op + " " + detail);
    }

    private SecretVault vault() {
        var v = vault.getIfAvailable();
        if (v == null) throw BizException.of(ErrorCode.INVOICE_KEY_UNAVAILABLE);
        return v;
    }
}
