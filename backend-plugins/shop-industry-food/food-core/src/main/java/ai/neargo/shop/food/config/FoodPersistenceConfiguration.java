package ai.neargo.shop.food.config;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.config.PlatformWritePrerequisites;
import ai.neargo.shop.common.config.IndustryTableMapper;
import ai.neargo.shop.common.config.TradeTableMapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ConfigRevisionMapper;
import ai.neargo.shop.food.mapper.FoodProductionEvidenceMapper;
import org.mybatis.spring.mapper.MapperFactoryBean;
import javax.sql.DataSource;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.core.env.Environment;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.FilterType;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration(proxyBeanMethods = false)
@ConditionalOnFoodEnabled
@Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
// 桌台、出品、预点单、桌车、批次、顾客会话在行业库；结账、收款意图、退菜在交易库：各按标记收到自己的句柄。
// 菜单、菜品、选项和还没定去处的表不打标记，留在主库模板
@MapperScan(basePackages = "ai.neargo.shop.food.mapper", markerInterface = TradeTableMapper.class,
        sqlSessionTemplateRef = "foodTradeSqlSessionTemplate")
@MapperScan(basePackages = "ai.neargo.shop.food.mapper", markerInterface = IndustryTableMapper.class,
        sqlSessionTemplateRef = "foodIndustrySqlSessionTemplate")
@MapperScan(basePackages = "ai.neargo.shop.food.mapper", markerInterface = BaseMapper.class,
        excludeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE,
                classes = {TradeTableMapper.class, IndustryTableMapper.class}),
        sqlSessionTemplateRef = "foodSqlSessionTemplate")
public class FoodPersistenceConfiguration {
    @Bean
    MapperFactoryBean<FoodProductionEvidenceMapper> foodProductionEvidenceMapper(
            @Qualifier("foodIndustrySqlSessionTemplate") SqlSessionTemplate template) {
        var factory = new MapperFactoryBean<>(FoodProductionEvidenceMapper.class);
        factory.setSqlSessionTemplate(template);
        return factory;
    }

    /** Explicit registration keeps immutable publications outside generic BaseMapper update/delete APIs. */
    @Bean
    MapperFactoryBean<ConfigRevisionMapper> foodConfigRevisionMapper(
            @Qualifier("foodIndustrySqlSessionTemplate") SqlSessionTemplate template) {
        var factory = new MapperFactoryBean<>(ConfigRevisionMapper.class);
        factory.setSqlSessionTemplate(template);
        return factory;
    }

    @Bean
    @DependsOnDatabaseInitialization
    FoodSchemaReady foodSchemaReady(@Qualifier("dataSource") DataSource dataSource,
            @Qualifier(ModuleDataSources.TRADE_DATA_SOURCE) DataSource trade,
            @Qualifier(ModuleDataSources.INDUSTRY_DATA_SOURCE) DataSource industry, FoodProperties properties,
            ObjectProvider<PlatformWritePrerequisites> writePrerequisites, Environment environment) {
        var validator = new FoodSchemaValidator(writePrerequisites.getIfAvailable(PlatformWritePrerequisites::new));
        FoodSchemaReady schema = validator.initialize(dataSource, trade, industry,
                properties.migration().mode(), FoodFeatures.of(environment));
        if (!schema.ready()) throw new IllegalStateException("Food prerequisites missing: " + schema.missingCapabilities());
        return schema;
    }

    @Bean
    FoodDataScopeRegistration foodDataScopeRegistration() { return new FoodDataScopeRegistration(); }

    /** Gate mapper access on schema validation while retaining the platform factory and transaction manager. */
    @Bean
    SqlSessionTemplate foodSqlSessionTemplate(@Qualifier("sqlSessionFactory") SqlSessionFactory factory,
            @Qualifier("dataSource") DataSource source,
            @Qualifier("transactionManager") PlatformTransactionManager manager, FoodSchemaReady schema) {
        if (!schema.ready() || factory.getConfiguration().getEnvironment().getDataSource() != source
                || !(manager instanceof DataSourceTransactionManager primary) || primary.getDataSource() != source)
            throw new IllegalStateException("Food requires the platform primary factory and transaction manager");
        return new SqlSessionTemplate(factory);
    }

    /** 行业句柄上的模板：同一条要求，工厂、数据源、事务管理器必须是同一个库（未绑定时就是主库）。 */
    @Bean
    SqlSessionTemplate foodIndustrySqlSessionTemplate(
            @Qualifier(ModuleDataSources.INDUSTRY_SQL_SESSION_FACTORY) SqlSessionFactory factory,
            @Qualifier(ModuleDataSources.INDUSTRY_DATA_SOURCE) DataSource source,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager, FoodSchemaReady schema) {
        if (!schema.ready() || factory.getConfiguration().getEnvironment().getDataSource() != source
                || !(manager instanceof DataSourceTransactionManager industry) || industry.getDataSource() != source)
            throw new IllegalStateException("Food industry mappers require one industry factory, datasource and transaction manager");
        return new SqlSessionTemplate(factory);
    }

    /** 交易句柄上的模板：结账、收款意图、退菜，与宿主订单、付款同库。 */
    @Bean
    SqlSessionTemplate foodTradeSqlSessionTemplate(
            @Qualifier(ModuleDataSources.TRADE_SQL_SESSION_FACTORY) SqlSessionFactory factory,
            @Qualifier(ModuleDataSources.TRADE_DATA_SOURCE) DataSource source,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager, FoodSchemaReady schema) {
        if (!schema.ready() || factory.getConfiguration().getEnvironment().getDataSource() != source
                || !(manager instanceof DataSourceTransactionManager trade) || trade.getDataSource() != source)
            throw new IllegalStateException("Food trade mappers require one trade factory, datasource and transaction manager");
        return new SqlSessionTemplate(factory);
    }

    public static final class PersistenceEnabled implements Condition {
        @Override public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return !"off".equalsIgnoreCase(context.getEnvironment().getProperty("shop.food.migration.mode", "validate"));
        }
    }
}
