package ai.neargo.shop.food.policy;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.food.dto.CreatePolicyReq;
import ai.neargo.shop.food.dto.SaveCalendarReq;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 命令摘要已落库，用来认重复请求。期望值取自改用公共组件之前的实现，不能跟着代码改。 */
class FoodCommandFingerprintTest {
    @Test
    void hashStaysTheSame() {
        assertThat(FoodCommandFingerprint.hash())
                .isEqualTo("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
        assertThat(FoodCommandFingerprint.hash(""))
                .isEqualTo("df3f619804a92fdb4057192dc43dd748ea778adc52bc498ce80524c014b81119");
        assertThat(FoodCommandFingerprint.hash("送单", "", "A-1", "👍"))
                .isEqualTo("ba388ab4fe1c1638c1600c1148cd828d0ac3de85c34d031e0b13b7580e44255e");
    }

    @Test
    void fieldBoundariesCount() {
        assertThat(FoodCommandFingerprint.hash("ab", "c"))
                .isEqualTo("f2939f903016e5bb29b1e4a61cdbd376220ca03a24180b39995f2d50f2e0a647");
        assertThat(FoodCommandFingerprint.hash("a", "bc"))
                .isEqualTo("b534ce16ac9c8b36823f39a395ce8e0e3c7ad9605b82b5444f18cadacd217a5d");
    }

    @Test
    void scopePolicyAndCalendarStayTheSame() {
        assertThat(FoodCommandFingerprint.scope("CREATE_MENU", "E1", "S1"))
                .isEqualTo("FOOD:v1:10f6306661a433ed3f64753f40c8b05696a22bfcadcce9418823b325dd50557b");
        assertThat(FoodCommandFingerprint.policy(new CreatePolicyReq("Asia/Taipei", 240,
                Instant.parse("2026-12-01T00:00:00Z"), "POSTPAY", List.of("B", "A", "B"), " ", 3L)))
                .isEqualTo("b44b4e15ea24b815ffa189b37c4cee98cc7745676f97d963b43f3d19f6e06626");
        var intervals = List.of("10:00-14:00", "17:00-21:00");
        assertThat(FoodCommandFingerprint.calendar(LocalDate.parse("2026-12-25"),
                new SaveCalendarReq("OPEN", intervals, 2L), intervals))
                .isEqualTo("d16e141a80cd9635d64aee8714fad0e5b5e278b583e83758ae63562f58aa7ade");
    }
}
