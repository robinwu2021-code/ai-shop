package ai.neargo.shop.common.codec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;

/** 期望值是固定样例，与旧实现的真实输出一致。摘要已落库，这里红了不能改期望值。 */
class DigestsTest {

    private static final String ZH = "中文门店·珍珠奶茶";

    @Test
    void sha256KeepsTheStoredFormat() {
        assertThat(Digests.sha256Hex("")).isEqualTo("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
        assertThat(Digests.sha256Hex(ZH)).isEqualTo("82dcb973d360a25de580ccd80e62f5d94fe1f6f20123b20efdf7c54731a1b3e3");
        assertThat(Digests.sha256Hex("店a\n".repeat(4000))).isEqualTo("aceee447d2638d7b024bb02847e1df5e7925b1b6779711d97775ef39658f6ddc");
        assertThat(Digests.sha256Hex(ZH.getBytes(StandardCharsets.UTF_8))).isEqualTo(Digests.sha256Hex(ZH));
        assertThat(HexFormat.of().formatHex(Digests.sha256(new byte[0]))).isEqualTo(Digests.sha256Hex(""));
    }

    @Test
    void hmacKeepsTheSignedFormat() {
        assertThat(HexFormat.of().formatHex(Digests.hmacSha256(utf8("k"), utf8(ZH))))
                .isEqualTo("e18bdd12072c7f6936ec5bc981965673908eaa2a6e5848b93e6e466fe7f01ca6");
    }

    /** 旧的各份实现都是这样：空值直接 NPE，空密钥由 JDK 拒绝。 */
    @Test
    void missingInputIsNotTurnedIntoADigest() {
        assertThatThrownBy(() -> Digests.sha256Hex((String) null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> Digests.hmacSha256(new byte[0], new byte[0])).isInstanceOf(IllegalArgumentException.class);
    }

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
