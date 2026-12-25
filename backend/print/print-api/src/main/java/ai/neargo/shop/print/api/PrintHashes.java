package ai.neargo.shop.print.api;

import ai.neargo.shop.common.codec.Digests;

public final class PrintHashes {
    private PrintHashes() {}

    public static String sha256(String value) {
        return Digests.sha256Hex(value);
    }

    public static String sha256(byte[] value) {
        return Digests.sha256Hex(value);
    }
}
