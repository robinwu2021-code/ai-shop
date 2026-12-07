package ai.neargo.secret.core;

import java.util.Map;

/**
 * 云 KMS / HSM 的最小端口（适配器模式的目标接口）。主密钥永不离开 KMS，本进程只调用加密 / 解密。
 *
 * <p>落地时为具体厂商写一个适配器 Bean，由 {@code neargo.secret.kms.vendor} 选定（{@link KmsClients}）。首选 Google Cloud KMS：
 * {@code encrypt/decrypt} 对应 {@code KeyManagementServiceClient.encrypt/decrypt}，keyId 为
 * {@code projects/<p>/locations/<l>/keyRings/<r>/cryptoKeys/<k>}，{@code context} 按键排序序列化为
 * {@code additionalAuthenticatedData}；{@code usable} 对应 {@code getCryptoKey} 且主版本 ENABLED。其他厂商同理。实现要求：
 * <ul>
 *   <li>{@code context} 作为 KMS 加密上下文（AWS EncryptionContext / 阿里云 EncryptionContext）原样传递，解密时必须一致；</li>
 *   <li>按命名空间授权：支付进程的身份只被授予 PAY 命名空间的 key id；</li>
 *   <li>异常不得包含明文或数据密钥；网络失败抛 {@link IllegalStateException}，认证失败抛
 *       {@code SecretException(INTEGRITY)}。</li>
 * </ul>
 */
public interface KmsClient {

    /** 厂商名，必须与 {@code neargo.secret.kms.vendor} 取值一致：{@link KmsClients#GCP} / ALIYUN_KMS / AWS_KMS / HSM */
    String vendor();

    /** 本进程身份能否使用该 key（启动检查；只读调用，如 DescribeKey） */
    boolean usable(String keyId);

    byte[] encrypt(String keyId, byte[] plaintext, Map<String, String> context);

    byte[] decrypt(String keyId, byte[] ciphertext, Map<String, String> context);
}
