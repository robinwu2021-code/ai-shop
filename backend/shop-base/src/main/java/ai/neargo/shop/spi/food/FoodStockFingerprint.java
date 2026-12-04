package ai.neargo.shop.spi.food;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

/** Shared canonical fingerprint hash (food's local stock ledger is retired; only the hash remains in use). */
public final class FoodStockFingerprint {
    private FoodStockFingerprint() {}
    public static String sha256(String value) {
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}
        catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }
}
