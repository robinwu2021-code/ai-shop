package ai.neargo.shop.beauty.config;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.config.IndustryTableMapper;

import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FullyQualifiedAnnotationBeanNameGenerator;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import javax.sql.DataSource;

/**
 * 美业只连行业库：预约、资源预约引擎（{@code rsv_*}）、门店策略与服务执行（工单、任务、步骤、绑定、提交、接待）
 * 都在 {@code n_industry}（TDD-美业预约收口行业库 B2/B3），按标记收到行业句柄。交易事实一律经宿主端口产生，
 * 美业不装配交易句柄（清单 M1，由 {@code BeautyArchitectureTest} 守住）。
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBeautyEnabled
@EnableTransactionManagement
// 全限定名作 bean 名：平台 shop-merchant 的 BookingMappers 在 B5 删除前与美业同名，简单名会撞
@MapperScan(basePackages = {"ai.neargo.shop.beauty.mapper", "ai.neargo.shop.beauty.booking.mapper"},
        markerInterface = IndustryTableMapper.class,
        sqlSessionTemplateRef = "beautyIndustrySqlSessionTemplate",
        nameGenerator = FullyQualifiedAnnotationBeanNameGenerator.class)
public class BeautyPersistenceConfiguration {
    @Bean
    BeautyDataScopeRegistration beautyDataScopeRegistration() {
        return new BeautyDataScopeRegistration();
    }

    @Bean
    @ConditionalOnMissingBean(name = "beautySchemaReady")
    BeautySchemaReady beautySchemaReady(
            @Qualifier(ModuleDataSources.INDUSTRY_DATA_SOURCE) DataSource industry,
            ObjectProvider<BeautyProperties> properties) {
        // 美业 Flyway 在行业库上（TDD-美业结账改走零售门店订单 R11），再按实体全部列核对
        var configured = properties.getIfAvailable();
        return BeautySchemaCheck.initialize(industry,
                configured == null ? BeautyProperties.MigrationMode.VALIDATE : configured.migration().mode());
    }
    @Bean
    SqlSessionTemplate beautyIndustrySqlSessionTemplate(
            @Qualifier(ModuleDataSources.INDUSTRY_SQL_SESSION_FACTORY) SqlSessionFactory factory,
            @Qualifier(ModuleDataSources.INDUSTRY_DATA_SOURCE) DataSource source,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager,
            BeautySchemaReady schema) {
        // 同一条要求：工厂、数据源、事务管理器必须是同一个库（行业句柄未绑定时就是主库）
        if (factory.getConfiguration().getEnvironment().getDataSource() != source
                || !(manager instanceof DataSourceTransactionManager industry)
                || industry.getDataSource() != source) {
            throw new IllegalStateException(
                    "Beauty industry mappers require one industry factory, datasource and transaction manager");
        }
        return new SqlSessionTemplate(factory);
    }
}
