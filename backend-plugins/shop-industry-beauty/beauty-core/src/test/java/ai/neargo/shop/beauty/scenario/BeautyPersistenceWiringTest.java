package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

import javax.sql.DataSource;

/** Factory identity checks are separate from the real SQL/transaction acceptance suite. */
class BeautyPersistenceWiringTest {
    private Class<?> configuration() {
        return assertDoesNotThrow(
                () -> Class.forName("ai.neargo.shop.beauty.config.BeautyPersistenceConfiguration"));
    }

    private ApplicationContextRunner runner(boolean wrongFactory, boolean wrongTransaction) {
        DataSource primary = mock(DataSource.class);
        var factory = mock(SqlSessionFactory.class);
        var mybatis = new Configuration();
        mybatis.setEnvironment(new Environment("primary", new JdbcTransactionFactory(),
                wrongFactory ? mock(DataSource.class) : primary));
        when(factory.getConfiguration()).thenReturn(mybatis);
        Class<?> ready =
                assertDoesNotThrow(
                        () -> Class.forName("ai.neargo.shop.beauty.config.BeautySchemaReady"));
        Object token =
                assertDoesNotThrow(() -> ready.getConstructor(String.class).newInstance("design"));
        return new ApplicationContextRunner().withUserConfiguration(configuration()).withUserConfiguration(BeautyModuleHandles.class)
                .withBean("dataSource", DataSource.class, () -> primary)
                .withBean("sqlSessionFactory", SqlSessionFactory.class, () -> factory)
                .withBean("transactionManager", DataSourceTransactionManager.class,
                        () -> new DataSourceTransactionManager(wrongTransaction ? mock(DataSource.class) : primary))
                .withBean("beautySchemaReady", Object.class, () -> token);
    }

    @Test
    void disabledDoesNotLoadPersistenceOrRequirePrimary() {
        new ApplicationContextRunner().withUserConfiguration(configuration()).withUserConfiguration(BeautyModuleHandles.class)
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(SqlSessionTemplate.class));
    }

    @Test
    void enabledRequiresPrimaryAndCannotSilentlySkipSchema() {
        new ApplicationContextRunner().withUserConfiguration(configuration()).withUserConfiguration(BeautyModuleHandles.class)
                .withPropertyValues("shop.beauty.enabled=true")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void onlyTradeAndIndustryTemplatesAndNoGlobalFlyway() {
        // 美业只连两个库（TDD-美业清理旧库链接与旧代码 AC1）：没有走主库的模板；测试里两个句柄未绑定时是主库的别名
        runner(false, false).withPropertyValues("shop.beauty.enabled=true").run(context -> {
            assertThat(context).hasNotFailed().doesNotHaveBean("beautySqlSessionTemplate");
            assertThat(context.getBean("beautyTradeSqlSessionTemplate", SqlSessionTemplate.class)
                    .getSqlSessionFactory()).isSameAs(context.getBean("sqlSessionFactory"));
            assertThat(context.getBean("beautyIndustrySqlSessionTemplate", SqlSessionTemplate.class)
                    .getSqlSessionFactory()).isSameAs(context.getBean("sqlSessionFactory"));
            assertThat(context.getBeansOfType(Flyway.class)).isEmpty();
        });
    }

    @Test
    void rejectsPaymentOrInventoryFactory() {
        runner(true, false).withPropertyValues("shop.beauty.enabled=true")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void rejectsAnotherTransactionDataSource() {
        runner(false, true).withPropertyValues("shop.beauty.enabled=true")
                .run(context -> assertThat(context).hasFailed());
    }
}
