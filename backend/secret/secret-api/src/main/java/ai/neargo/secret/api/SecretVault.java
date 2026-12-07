package ai.neargo.secret.api;

/**
 * 进程内的密文保险柜：<b>全平台唯一的解密点</b>（表结构说明 §3.2）。
 *
 * <p>信封加密：每段密文一把随机数据密钥（AES-256-GCM），数据密钥再由本命名空间的主密钥包裹；
 * 附加认证数据绑定 {@code id + namespace + owner_type + owner_id + env} —— 密文被挪到别的行即解密失败。
 *
 * <p>环境（SANDBOX / PRODUCTION）不是参数：它是进程的属性（{@code neargo.secret.env}），
 * 生产密钥因此永远进不了沙箱进程的手。没配置环境的进程一律拒绝加解密。
 *
 * <p>它是库，不是服务：不要把它包成一个返回明文的远程接口 —— 那会让明文走网络。
 */
public interface SecretVault {

    /** 封存一段敏感字段（purpose = SENSITIVE_FIELD），返回业务表要存的引用 */
    SecretRef seal(KeyOwner owner, byte[] plaintext);

    /**
     * 解开一段密文。
     *
     * @param namespace 调用方所属命名空间；与密文的不一致直接拒绝（{@link SecretException.Reason#NAMESPACE_MISMATCH}）
     */
    byte[] open(SecretNamespace namespace, SecretRef ref);

    /**
     * 按期望归属解开：命名空间、{@code owner_type}、{@code owner_id} 三项都与密文行一致才解密。
     *
     * <p>业务表只存 blob id，id 指错了行（换库没迁、手工改库）时，{@link #open(SecretNamespace, SecretRef)}
     * 只能拦住跨命名空间的那一种；同命名空间的别人那一行会被静默解开。业务读自己的密文一律用本方法。
     *
     * <p>默认实现拒绝：不能核对归属的保险柜不得假装核对过。
     *
     * @throws SecretException {@link SecretException.Reason#OWNER_MISMATCH}：密文不是封给 {@code expected} 的
     */
    default byte[] open(KeyOwner expected, SecretRef ref) {
        throw new UnsupportedOperationException(getClass().getName() + " cannot check the owner of a secret blob");
    }
}
