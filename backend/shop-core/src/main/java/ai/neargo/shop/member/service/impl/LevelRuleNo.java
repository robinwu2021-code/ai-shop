package ai.neargo.shop.member.service.impl;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** 等级规则号：由租户与主体推出，同一主体永远是同一个号。已发布的规则按它取，算法不能改。 */
final class LevelRuleNo {
    private LevelRuleNo() {
    }

    static String of(String tenantNo, String entityNo) {
        var framed = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(framed)) {
            for (String value : new String[] {tenantNo, entityNo}) {
                byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
                out.writeInt(bytes.length);
                out.write(bytes);
            }
            return "GR" + HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(framed.toByteArray())).substring(0, 20);
        } catch (IOException | NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
