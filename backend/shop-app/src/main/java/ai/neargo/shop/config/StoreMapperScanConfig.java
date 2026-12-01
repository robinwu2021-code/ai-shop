package ai.neargo.shop.config;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.config.ProductTableMapper;
import ai.neargo.shop.common.config.TradeTableMapper;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FullyQualifiedAnnotationBeanNameGenerator;
import org.springframework.context.annotation.Import;

/**
 * 门店交易库（n_trade_full）按设计 DDL 生成的实体 Mapper（包根 {@code ai.neargo.shop.store}，
 * 重构方案 M0/S1，docs/technical/交易开发清单/40-重构方案.md）。
 *
 * <p>与旧 Mapper 并存、按入口逐个切换：包根不在现有交易/商品扫描根之下，不会被扫两次；
 * bean 名用全限定名，避开旧集合类里同名的内层 Mapper（如 {@code BookingMappers.ResourceMapper}）。
 *
 * <p>商品三组（商品句柄）始终装配：H2 测试库的商品表已是设计结构（{@code schema-product-test.sql}）。
 * 交易各组（交易句柄）默认不装配（{@code shop.store.mappers.trade.enabled}）：H2 的同名交易表仍是旧结构，
 * 装上后 Mapper 冒烟会失败；S2 起随测试库一起打开。在此之前它们的语句由 {@code TradeMapperPrepareNativeTest} 预编译验证。
 */
@Configuration(proxyBeanMethods = false)
@MapperScan(basePackages = "ai.neargo.shop.store.mapper", markerInterface = ProductTableMapper.class,
        sqlSessionFactoryRef = ModuleDataSources.PRODUCT_SQL_SESSION_FACTORY,
        nameGenerator = FullyQualifiedAnnotationBeanNameGenerator.class)
@Import(StoreMapperScanConfig.Trade.class)
public class StoreMapperScanConfig {

    /** 交易各组：随 S2 起的测试库就绪后默认打开。 */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(name = "shop.store.mappers.trade.enabled", havingValue = "true")
    @MapperScan(basePackages = "ai.neargo.shop.store.mapper", markerInterface = TradeTableMapper.class,
            sqlSessionFactoryRef = ModuleDataSources.TRADE_SQL_SESSION_FACTORY,
            nameGenerator = FullyQualifiedAnnotationBeanNameGenerator.class)
    static class Trade {
    }
}
