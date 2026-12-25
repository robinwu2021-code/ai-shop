package ai.neargo.shop.commerce.policy;

import ai.neargo.shop.common.codec.Digests;

/** 长度编码避免分隔符碰撞；不归一大小写、不纳入Token或本地账号号。 */
public final class ChannelIdentity {
    private ChannelIdentity() {}

    public static String storeKey(
            String namespace, boolean accountScoped, String externalAccount, String externalStore) {
        required(namespace);
        required(externalStore);
        if (accountScoped) required(externalAccount);
        return hash(
                part(namespace) + part(accountScoped ? externalAccount : "") + part(externalStore));
    }

    public static String hash(String input) {
        return Digests.sha256Hex(input);
    }

    public static String part(String value) {
        required(value);
        return value.length() + ":" + value;
    }

    private static void required(String value) {
        if (value == null) throw new IllegalArgumentException("Missing identity component");
    }
}
