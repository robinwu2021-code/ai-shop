package ai.neargo.shop.member.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 期望值由改动前的实现产生：号变了，已发布的等级规则就找不到了。 */
class LevelRuleNoTest {
    @Test
    void staysTheSameForPublishedRules() {
        assertThat(LevelRuleNo.of("MAIN", "E1")).isEqualTo("GR88983c6301983a0a5484");
        // 长度按 UTF-8 字节数，不是字符数
        assertThat(LevelRuleNo.of("租户", "主体一")).isEqualTo("GR888f9c2367e74c5f4a25");
    }

    @Test
    void keepsTheTwoPartsApart() {
        assertThat(LevelRuleNo.of("MAINE", "1")).isEqualTo("GR876e36f32792d4cf517c");
    }
}
