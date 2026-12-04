package ai.neargo.shop.beauty.config;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.config.IndustryTableMapper;
import ai.neargo.shop.common.config.TradeTableMapper;

import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FullyQualifiedAnnotationBeanNameGenerator;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;

/** 美业只连两个库：行业库与门店交易库，按 Mapper 标记各走各的句柄；不再有走主库的 Mapper。 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBeautyEnabled
// 美业的预约（含过渡的预约操作表）在门店交易库（ADR-068）：按标记收到交易句柄；门店策略与服务执行（工单、任务、
// 步骤、绑定、提交、参与、接待）在行业库：按标记收到行业句柄
@MapperScan(basePackages = "ai.neargo.shop.beauty.mapper", markerInterface = TradeTableMapper.class,
        sqlSessionTemplateRef = "beautyTradeSqlSessionTemplate",
        nameGenerator = FullyQualifiedAnnotationBeanNameGenerator.class)
// 资源预约引擎的 rsv_* 也在行业库（TDD-美业预约收口行业库 §2.5 B2）。两处都用全限定名作 bean 名：
// 平台 shop-merchant 的 BookingMappers 在 B5 删除前与美业同名（bookingMappers.PersonnelSkillMapper），简单名会撞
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
            @Qualifier(ModuleDataSources.TRADE_DATA_SOURCE) DataSource trade,
            @Qualifier(ModuleDataSources.INDUSTRY_DATA_SOURCE) DataSource industry) {
        // 美业私有迁移已退役（TDD-美业域迁移新库第 15 项）：每个句柄只核对美业在那个库上用到的表
        BeautySchemaCheck.verify(trade, industry);
        return new BeautySchemaReady(BeautySchemaReady.DESIGN);
    }
    @Bean
    SqlSessionTemplate beautyTradeSqlSessionTemplate(
            @Qualifier(ModuleDataSources.TRADE_SQL_SESSION_FACTORY) SqlSessionFactory factory,
            @Qualifier(ModuleDataSources.TRADE_DATA_SOURCE) DataSource source,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager,
            BeautySchemaReady schema) {
        // 工厂、数据源、事务管理器必须是同一个库（交易句柄未绑定时就是主库）
        if (factory.getConfiguration().getEnvironment().getDataSource() != source
                || !(manager instanceof DataSourceTransactionManager trade)
                || trade.getDataSource() != source) {
            throw new IllegalStateException(
                    "Beauty trade mappers require one trade factory, datasource and transaction manager");
        }
        return new SqlSessionTemplate(factory);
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
