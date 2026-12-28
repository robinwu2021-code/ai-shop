package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.annotation.ImportCandidates;

/** Core is discovered from its jar. Persistence owns schema checks before the business graph loads. */
class BeautyConditionalWiringTest {
    @Test
    void discoversBeautyConfiguration() {
        assertThat(ImportCandidates.load(AutoConfiguration.class, getClass().getClassLoader()).getCandidates())
                .contains("ai.neargo.shop.beauty.config.BeautyPersistenceAutoConfiguration",
                        "ai.neargo.shop.beauty.config.BeautyAutoConfiguration");
    }
}
