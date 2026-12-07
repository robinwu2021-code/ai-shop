package ai.neargo.secret.core;

import java.util.List;
import java.util.Map;

/**
 * 主密钥提供者工厂（策略 + 工厂方法）。每种主密钥托管方式一个实现，按 {@link #type()} 注册到 {@link MasterKeyProviders}。
 *
 * <p>主密钥托管方式由每条配置 {@code master-keys[n].provider} 声明（缺省 {@code ENV}），同一环境可混用两种，
 * 用于从注入式迁到 KMS：新 KMS 主密钥标 active、旧注入主密钥保留为只解密，生命周期任务逐条重新包裹后再移除旧条目。
 *
 * <p>新增托管方式（阿里云 KMS、AWS KMS、HSM）只需新增一个工厂 Bean，SEC 模块、凭据服务与渠道适配器都不用改。
 */
public interface MasterKeyProviderFactory {

    /** 与 {@code sec_master_key.provider} 一致：ENV / KMS / HSM */
    String type();

    /**
     * 启动前对全部环境的本类型条目做整体校验（任何写库或加载材料之前）。
     * 失败抛 {@link IllegalArgumentException}，消息不得包含材料。
     *
     * @param byEnvironment 环境（SANDBOX / PRODUCTION）→ 本类型的条目
     */
    void validate(Map<String, List<MasterKeyEntry>> byEnvironment);

    /** 为一个环境创建提供者；条目已通过 {@link #validate}。 */
    MasterKeyProvider create(String environment, List<MasterKeyEntry> entries);
}
