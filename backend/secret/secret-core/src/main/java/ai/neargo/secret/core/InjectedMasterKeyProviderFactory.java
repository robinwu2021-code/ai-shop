package ai.neargo.secret.core;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * {@code provider=ENV}：主密钥材料由部署配置注入（32 字节 Base64），进程内 AES-256-GCM 包裹数据密钥。
 * 这是当前“数据库信封加密”方案的主密钥层：数据密钥与密文在 {@code sec_*} 表，主密钥在受限配置文件。
 */
public final class InjectedMasterKeyProviderFactory implements MasterKeyProviderFactory {

    public static final String TYPE = "ENV";

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public void validate(Map<String, List<MasterKeyEntry>> byEnvironment) {
        var owners = new HashMap<String, String>();
        byEnvironment.forEach((env, entries) -> {
            for (MasterKeyEntry key : entries) {
                byte[] raw = decode(key);
                try {
                    if (raw.length != 32) {
                        throw new IllegalArgumentException("SEC master key " + key.alias() + " requires 32 bytes");
                    }
                    String previous = owners.putIfAbsent(sha256(raw), env);
                    if (previous != null && !previous.equals(env)) {
                        throw new IllegalArgumentException("SEC master material must be distinct across environments");
                    }
                } finally {
                    Arrays.fill(raw, (byte) 0);
                }
            }
        });
    }

    private static byte[] decode(MasterKeyEntry key) {
        try {
            return Base64.getDecoder().decode(key.material() == null ? "" : key.material().trim());
        } catch (IllegalArgumentException invalid) {
            // 不把材料拼进消息
            throw new IllegalArgumentException("SEC master key " + key.alias() + " is not valid Base64");
        }
    }

    private static String sha256(byte[] raw) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    @Override
    public MasterKeyProvider create(String environment, List<MasterKeyEntry> entries) {
        return new InjectedMasterKeyProvider(entries.stream()
                .map(k -> new InjectedMasterKeyProvider.Entry(k.alias(), k.namespace(), k.material(), k.active()))
                .toList());
    }
}
