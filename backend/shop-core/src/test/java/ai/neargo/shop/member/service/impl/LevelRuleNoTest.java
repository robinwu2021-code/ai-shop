package ai.neargo.shop.member.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 期望值由改动前的实现产生：号变了，已发布的等级规则就找不到了。 */
class LevelRuleNoTest {
    @Test
    void staysTheSameForPublishedRules() {
        assertThat(LevelRuleNo.of("MAIN", "E1")).isEqualTo("GR88983c6301983a0a5484");
    }
}
