package ai.neargo.secret.core;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * KMS 厂商选择（策略注册表）：类路径上可以同时有多个 {@link KmsClient} 适配器，由 {@code neargo.secret.kms.vendor} 选定一个。
 * 规划中的厂商名：{@value #GCP}（首选）、{@value #ALIYUN}、{@value #AWS}、{@value #HSM}。新增方案只需增加一个适配器 Bean。
 */
public final class KmsClients {

    public static final String GCP = "GCP_KMS";
    public static final String ALIYUN = "ALIYUN_KMS";
    public static final String AWS = "AWS_KMS";
    public static final String HSM = "HSM";

    private KmsClients() {
    }

    /**
     * @param vendor  配置值；为空表示不使用 KMS（返回 null，KMS 条目会在校验时失败）
     * @param clients 容器中的全部适配器
     */
    public static KmsClient select(String vendor, List<KmsClient> clients) {
        if (vendor == null || vendor.isBlank()) {
            if (clients.size() > 1) {
                throw new IllegalStateException("several KmsClient adapters installed " + vendors(clients)
                        + "; set neargo.secret.kms.vendor");
            }
            return clients.isEmpty() ? null : clients.getFirst();
        }
        String wanted = vendor.trim().toUpperCase(Locale.ROOT);
        var matches = clients.stream().filter(c -> wanted.equals(c.vendor())).toList();
        if (matches.size() != 1) {
            throw new IllegalStateException("neargo.secret.kms.vendor=" + wanted + " has " + matches.size()
                    + " adapters; installed " + vendors(clients));
        }
        return matches.getFirst();
    }

    private static Set<String> vendors(List<KmsClient> clients) {
        return clients.stream().map(KmsClient::vendor).collect(Collectors.toCollection(java.util.TreeSet::new));
    }
}
