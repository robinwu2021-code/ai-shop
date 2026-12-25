package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.config.BeautyDeploymentConfiguration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.util.ClassUtils;

/**
 * 宿主的构建形态（{@code beauty.build.shape}：retail / embedded / standalone）与运行时的美业开关要对得上，不连数据库。
 * 只装部署校验与美业的入口自动装配，不起整个宿主；整机启动见 {@link BeautyReceptionIdentityIT}（要 MySQL）。
 */
class BeautyEmbeddedWiringTest {
    private static final String WEB = "ai.neargo.shop.beauty.config.BeautyWebAutoConfiguration";
    private static final String CORE = "ai.neargo.shop.beauty.config.BeautyAutoConfiguration";
    private static final String SHAPE = System.getProperty("beauty.build.shape", "retail");

    @Test
    void hostClasspathMatchesSelectedBuild() {
        assertThat(present(WEB)).isEqualTo(!SHAPE.equals("retail"));
        assertThat(present(CORE)).isEqualTo(SHAPE.equals("embedded"));
        assertThat(present("ai.neargo.shop.beauty.server.BeautyApplication")).isFalse();
    }

    /** 与构建形态一致才起得来；零售包两种都拒绝。 */
    @ParameterizedTest
    @ValueSource(strings = {"embedded", "standalone"})
    void enabledDeploymentMustMatchBuildShape(String deployment) {
        host().withPropertyValues("shop.beauty.enabled=true", "shop.beauty.deployment=" + deployment)
                .run(context -> {
                    if (SHAPE.equals(deployment)) {
                        assertThat(context).hasNotFailed().hasSingleBean(BeautyDeploymentConfiguration.class);
                        assertThat(context.getBeansOfType(type(WEB))).hasSize(1);
                    } else {
                        assertThat(context).hasFailed();
                        assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(IllegalStateException.class);
                    }
                });
    }

    @Test
    void missingOrInvalidDeploymentIsRejected() {
        host().withPropertyValues("shop.beauty.enabled=true").run(context -> assertThat(context).hasFailed());
        host().withPropertyValues("shop.beauty.enabled=true", "shop.beauty.deployment=typo")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void disabledBeautyLeavesTheHostAlone() {
        host().withPropertyValues("shop.beauty.enabled=false").run(context -> {
            assertThat(context).hasNotFailed().doesNotHaveBean(BeautyDeploymentConfiguration.class);
            if (present(WEB)) assertThat(context.getBeansOfType(type(WEB))).isEmpty();
        });
    }

    private static ApplicationContextRunner host() {
        List<Class<?>> plugins = new ArrayList<>();
        for (String name : List.of(WEB, CORE)) {
            if (present(name)) plugins.add(type(name));
        }
        return new ApplicationContextRunner().withPropertyValues("spring.profiles.active=api")
                .withUserConfiguration(BeautyDeploymentConfiguration.class)
                .withConfiguration(AutoConfigurations.of(plugins.toArray(Class<?>[]::new)));
    }

    private static boolean present(String name) {
        return ClassUtils.isPresent(name, BeautyEmbeddedWiringTest.class.getClassLoader());
    }

    private static Class<?> type(String name) {
        return ClassUtils.resolveClassName(name, BeautyEmbeddedWiringTest.class.getClassLoader());
    }
}
