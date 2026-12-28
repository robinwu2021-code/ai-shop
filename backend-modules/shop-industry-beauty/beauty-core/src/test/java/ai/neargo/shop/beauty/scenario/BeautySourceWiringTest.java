package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.beauty.config.BeautySourceConfiguration;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** A packaged module must fail early without its required persistence owner. */
class BeautySourceWiringTest {
    @Test
    void missingPersistenceFailsAtStartup() {
        new ApplicationContextRunner().withUserConfiguration(BeautySourceConfiguration.class)
                .run(context -> assertThat(context).hasFailed());
    }
}
