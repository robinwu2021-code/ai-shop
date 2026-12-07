package ai.neargo.secret.core;

import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * {@link KmsMasterKeyProvider} 的通用实现（适配器）：把 SEC 的“包裹 / 解包数据密钥”翻译成 {@link KmsClient} 的加密 / 解密。
 * 别名即 KMS key id，写入 {@code sec_master_key.kms_key_id}；SEC 的附加认证数据作为 KMS 加密上下文，
 * 因而“把包裹后的数据密钥搬到别的行”在 KMS 侧同样解不开。
 */
public final class KmsClientMasterKeyProvider implements KmsMasterKeyProvider {

    static final String CONTEXT_AAD = "sec-aad";
    static final String CONTEXT_ALIAS = "sec-master";

    private final KmsClient client;
    private final List<Descriptor> declared;
    private final Set<String> aliases;

    public KmsClientMasterKeyProvider(KmsClient client, List<Descriptor> declared) {
        this.client = Objects.requireNonNull(client);
        this.declared = List.copyOf(declared);
        this.aliases = declared.stream().map(Descriptor::alias).collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public List<Descriptor> declared() {
        return declared;
    }

    @Override
    public boolean has(String alias) {
        return aliases.contains(alias);
    }

    @Override
    public byte[] wrap(String alias, byte[] dataKey, byte[] aad) {
        return client.encrypt(require(alias), dataKey, context(alias, aad));
    }

    @Override
    public byte[] unwrap(String alias, byte[] wrapped, byte[] aad) {
        return client.decrypt(require(alias), wrapped, context(alias, aad));
    }

    private String require(String alias) {
        if (!has(alias)) {
            throw new IllegalStateException("KMS master key " + alias + " is not declared in this process");
        }
        return alias;
    }

    private static Map<String, String> context(String alias, byte[] aad) {
        return Map.of(CONTEXT_ALIAS, alias, CONTEXT_AAD, Base64.getUrlEncoder().withoutPadding().encodeToString(aad));
    }

    @Override
    public String toString() {
        return "KmsClientMasterKeyProvider[" + client.vendor() + ", aliases=" + aliases + "]";
    }
}
