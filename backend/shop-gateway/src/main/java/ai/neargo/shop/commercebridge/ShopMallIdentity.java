package ai.neargo.shop.commercebridge;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.common.codec.Digests;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/** The raw identity remains in the authoritative session; commercial buyer keys are bounded. */
final class ShopMallIdentity {
    static String buyerKey(LoginUser user) {
        String kind =
                switch (user.subjectKind()) {
                    case USR -> "USR";
                    case MCH -> "MCH";
                    default -> throw new IllegalArgumentException("buyer kind required");
                };
        return buyerKey(kind, user.userNo());
    }

    static String buyerKey(String kind, String rawNo) {
        if (!"USR".equals(kind) && !"MCH".equals(kind))
            throw new IllegalArgumentException("buyer kind required");
        if (rawNo == null || rawNo.isBlank() || rawNo.length() > 64)
            throw new IllegalArgumentException("invalid buyer identity");
        byte[] digest = Digests.sha256(
                ("commerce-mall-buyer:v1:" + kind + ":" + rawNo).getBytes(StandardCharsets.UTF_8));
        return kind + ":" + Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
    }
}
