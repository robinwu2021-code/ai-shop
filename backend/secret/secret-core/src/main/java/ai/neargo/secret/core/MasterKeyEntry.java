package ai.neargo.secret.core;

import ai.neargo.secret.api.SecretNamespace;

/**
 * 一条主密钥配置（{@code neargo.secret.master-keys[n]}）。
 *
 * @param alias     写进 {@code sec_master_key.kms_key_id} 的名字：注入式是别名，KMS 是 key id —— 是名字，不是密钥
 * @param namespace 这把主密钥服务的命名空间
 * @param material  注入式（ENV）的 32 字节 Base64；KMS 条目必须为空
 * @param active    true = 本命名空间用于新加密的那一把；false = 只解密（轮换后保留到重新包裹完）
 * @param provider  托管方式：{@code ENV}（缺省）/ {@code KMS}，见 {@link MasterKeyProviders#typeOf}
 */
public record MasterKeyEntry(String alias, SecretNamespace namespace, String material, boolean active, String provider) {

    @Override
    public String toString() {
        return "MasterKeyEntry[alias=" + alias + ", namespace=" + namespace + ", active=" + active
                + ", provider=" + MasterKeyProviders.typeOf(this) + "]";
    }
}
