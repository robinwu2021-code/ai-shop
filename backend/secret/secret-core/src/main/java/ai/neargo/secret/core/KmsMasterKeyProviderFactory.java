package ai.neargo.secret.core;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * {@code provider=KMS}：别名是 KMS key id，配置里<b>不得</b>出现 material。需要容器中有一个 {@link KmsClient} 适配器 Bean；
 * 没有适配器时，只要配置了 KMS 条目就启动失败（fail closed），不会悄悄退回注入式。
 */
public final class KmsMasterKeyProviderFactory implements MasterKeyProviderFactory {

    public static final String TYPE = "KMS";

    private final Supplier<KmsClient> client;

    public KmsMasterKeyProviderFactory(Supplier<KmsClient> client) {
        this.client = client;
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public void validate(Map<String, List<MasterKeyEntry>> byEnvironment) {
        KmsClient kms = requireClient();
        byEnvironment.forEach((env, entries) -> entries.forEach(key -> {
            if (key.material() != null && !key.material().isBlank()) {
                throw new IllegalArgumentException("KMS master key " + key.alias() + " must not carry material in configuration");
            }
            if (!kms.usable(key.alias())) {
                throw new IllegalArgumentException("KMS master key " + key.alias() + " is not usable by this process (" + kms.vendor() + ")");
            }
        }));
    }

    @Override
    public MasterKeyProvider create(String environment, List<MasterKeyEntry> entries) {
        return new KmsClientMasterKeyProvider(requireClient(), entries.stream()
                .map(k -> new MasterKeyProvider.Descriptor(k.alias(), k.namespace(), k.active())).toList());
    }

    private KmsClient requireClient() {
        KmsClient kms = client.get();
        if (kms == null) {
            throw new IllegalArgumentException("master-keys declare provider=KMS but no KmsClient adapter is installed");
        }
        return kms;
    }
}
