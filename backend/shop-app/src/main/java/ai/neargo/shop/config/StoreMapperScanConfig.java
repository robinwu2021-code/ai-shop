package ai.neargo.shop.config;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.config.ProductTableMapper;
import ai.neargo.shop.common.config.TradeTableMapper;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FullyQualifiedAnnotationBeanNameGenerator;

/**
 * 门店交易库（n_trade_full）按设计 DDL 生成的实体 Mapper（包根 {@code ai.neargo.shop.store}，
 * 重构方案 M0，docs/technical/交易开发清单/40-重构方案.md）。
 *
 * <p>与旧 Mapper 并存、按入口逐个切换：包根不在现有交易/商品扫描根之下，不会被扫两次；
 * bean 名用全限定名，避开旧集合类里同名的内层 Mapper（如 {@code BookingMappers.ResourceMapper}）。
 *
 * <p><b>默认不装配</b>（{@code shop.store.mappers.enabled}）：测试用的 H2 库按旧迁移建表，同名表是旧结构，
 * 装上后 Mapper 冒烟会失败。第一个新服务接入时（方案 S1）连同测试库一起打开。在此之前，
 * 这些 Mapper 的语句由 {@code TradeMapperPrepareNativeTest} 在 n_trade_full 结构上预编译验证。
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "shop.store.mappers.enabled", havingValue = "true")
@MapperScan(basePackages = "ai.neargo.shop.store.mapper", markerInterface = TradeTableMapper.class,
        sqlSessionFactoryRef = ModuleDataSources.TRADE_SQL_SESSION_FACTORY,
        nameGenerator = FullyQualifiedAnnotationBeanNameGenerator.class)
@MapperScan(basePackages = "ai.neargo.shop.store.mapper", markerInterface = ProductTableMapper.class,
        sqlSessionFactoryRef = ModuleDataSources.PRODUCT_SQL_SESSION_FACTORY,
        nameGenerator = FullyQualifiedAnnotationBeanNameGenerator.class)
public class StoreMapperScanConfig {
}
