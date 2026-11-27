package ai.neargo.shop.food.config;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.food.assembler.FoodEventPrintDocumentAssembler;
import ai.neargo.shop.food.mapper.FoodKdsMapper;
import ai.neargo.shop.food.mapper.FoodStationRuntimeMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ActionLogMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SkuStationMapper;
import ai.neargo.shop.food.mapper.FoodMappers.StationMapper;
import ai.neargo.shop.food.port.LazyGoodsCatalogQueryPortImpl;
import ai.neargo.shop.food.service.FoodKdsService;
import ai.neargo.shop.food.service.FoodStationRuntimeService;
import ai.neargo.shop.food.service.StationService;
import ai.neargo.shop.food.service.impl.FoodKdsServiceImpl;
import ai.neargo.shop.food.service.impl.FoodStationRuntimeServiceImpl;
import ai.neargo.shop.food.service.impl.StationServiceImpl;
import ai.neargo.shop.idem.SysIdempotentMapper;
import ai.neargo.shop.idem.port.RequestIdempotencyPortImpl;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import ai.neargo.shop.spi.printing.PrintPort;

import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;

import tools.jackson.databind.ObjectMapper;

import java.time.Clock;

import javax.sql.DataSource;

/** Registers the local KDS runtime on its own configured industry connection. */
@AutoConfiguration(
        afterName = {
            "ai.neargo.shop.food.config.FoodAutoConfiguration",
            "ai.neargo.shop.food.channel.config.FoodPrintingClientConfiguration"
        })
@ConditionalOnFoodEnabled
@Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
public class FoodKdsAutoConfiguration {
    @Bean
    KdsPersistence foodKdsPersistence(
            @Value("${shop.food.kds.datasource:}") String configured,
            @Value("${shop.food.kds.station-catalog-enabled:false}") boolean stationCatalogEnabled,
            @Value("${shop.food.station-publication-enabled:false}") boolean stationPublicationEnabled,
            ConfigurableListableBeanFactory beans) {
        boolean dedicated = !configured.isBlank();
        if (stationCatalogEnabled && (!dedicated || stationPublicationEnabled)) {
            throw new IllegalStateException("Industry station catalog requires shop.food.kds.datasource and disabled station publication");
        }
        String name = dedicated ? configured.trim() : ModuleDataSources.INDUSTRY;
        String sourceName = ModuleDataSources.dataSource(name);
        if (dedicated && !beans.containsBeanDefinition(sourceName)) {
            throw new IllegalStateException("shop.food.kds.datasource must identify a named shop.datasources pool");
        }
        var source = beans.getBean(sourceName, DataSource.class);
        var manager = beans.getBean(ModuleDataSources.txManager(name), DataSourceTransactionManager.class);
        if (manager.getDataSource() != source) {
            throw new IllegalStateException("KDS mappers and transaction manager must use the same datasource");
        }
        if (dedicated) FoodSchemaValidator.validateKdsContract(source);
        return new KdsPersistence(name, source, manager);
    }

    @Bean
    FoodStationRuntimeMapper foodStationRuntimeMapper(KdsPersistence persistence) {
        return new FoodStationRuntimeMapper(new JdbcTemplate(persistence.source()));
    }

    @Bean
    FoodStationRuntimeService foodStationRuntimeService(
            FoodStationRuntimeMapper mapper,
            FoodKdsMapper kdsMapper,
            FoodKdsService kds,
            PrintPort printing,
            KdsPersistence persistence,
            ObjectMapper json) {
        return new FoodStationRuntimeServiceImpl(
                mapper, kdsMapper, kds, printing, persistence.manager(), Clock.systemUTC(), json);
    }

    @Bean
    FoodEventPrintDocumentAssembler foodEventPrintDocumentAssembler(
            FoodKdsMapper mapper, ObjectMapper json) {
        return new FoodEventPrintDocumentAssembler(mapper, json);
    }

    @Bean
    @ConditionalOnMissingBean(FoodKdsMapper.class)
    FoodKdsMapper foodKdsMapper(KdsPersistence persistence) {
        return new FoodKdsMapper(new JdbcTemplate(persistence.source()));
    }

    @Bean
    @ConditionalOnMissingBean(FoodKdsService.class)
    @ConditionalOnBean(PrintPort.class)
    FoodKdsService foodKdsService(
            FoodKdsMapper mapper,
            PrintPort printing,
            ObjectMapper json,
            KdsPersistence persistence) {
        return new FoodKdsServiceImpl(mapper, printing, json, persistence.manager(), Clock.systemUTC());
    }

    @Bean
    @ConditionalOnProperty(prefix = "shop.food.kds", name = "station-catalog-enabled", havingValue = "true")
    StationService industryStationService(KdsPersistence persistence, ConfigurableListableBeanFactory beans,
            ObjectMapper json, ObjectProvider<GoodsCatalogQueryPort> goods) {
        FoodSchemaValidator.validateStationCatalogContract(persistence.source());
        var factory = beans.getBean(ModuleDataSources.sqlSessionFactory(persistence.name()), SqlSessionFactory.class);
        if (factory.getConfiguration().getEnvironment().getDataSource() != persistence.source()) {
            throw new IllegalStateException("Station catalog mappers and transactions must use the KDS datasource");
        }
        var template = new SqlSessionTemplate(factory);
        return new StationServiceImpl(mapper(template, StationMapper.class),
                mapper(template, SkuStationMapper.class), mapper(template, ActionLogMapper.class),
                new RequestIdempotencyPortImpl(mapper(template, SysIdempotentMapper.class), json),
                json, persistence.manager(), new LazyGoodsCatalogQueryPortImpl(goods));
    }

    // Bind existing mapper interfaces to the named factory without registering competing mapper beans.
    private static <T> T mapper(SqlSessionTemplate template, Class<T> type) {
        var configuration = template.getConfiguration();
        if (!configuration.hasMapper(type)) configuration.addMapper(type);
        return template.getMapper(type);
    }

    record KdsPersistence(String name, DataSource source, PlatformTransactionManager manager) {}
}
