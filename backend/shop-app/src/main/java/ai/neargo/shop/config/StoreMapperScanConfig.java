package ai.neargo.shop.config;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.config.ProductTableMapper;
import ai.neargo.shop.common.config.TradeTableMapper;
import ai.neargo.shop.store.mapper.CommunityMappers.ArrivalBatchMapper;
import ai.neargo.shop.store.mapper.FulfillmentMappers.FulfillmentMapper;
import ai.neargo.shop.store.mapper.FulfillmentMappers.FulfillmentUnitMapper;
import ai.neargo.shop.store.mapper.PaymentMappers.SplitPlanMapper;
import ai.neargo.shop.store.mapper.PaymentMappers.SplitShareMapper;
import ai.neargo.shop.store.mapper.PaymentMappers.TerminalPaymentMapper;
import ai.neargo.shop.store.mapper.PaymentMappers.TerminalRefundMapper;
import ai.neargo.shop.store.mapper.PrintFactMappers.PrintFactMapper;
import ai.neargo.shop.store.mapper.QuoteMappers.PricingDefinitionMapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.annotation.MapperScan;
import org.mybatis.spring.mapper.MapperFactoryBean;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FullyQualifiedAnnotationBeanNameGenerator;
import org.springframework.context.annotation.Import;

/**
 * 门店交易库（n_trade_full）按设计 DDL 生成的实体 Mapper（包根 {@code ai.neargo.shop.store}，
 * 重构方案 M0/S1，docs/technical/交易开发清单/40-重构方案.md）。
 *
 * <p>与旧 Mapper 并存、按入口逐个切换：包根不在现有交易/商品扫描根之下，不会被扫两次；
 * bean 名用全限定名，避开旧集合类里同名的内层 Mapper。
 *
 * <p>商品三组（商品句柄）始终装配：H2 测试库的商品表已是设计结构（{@code schema-product-test.sql}）。
 * 交易各组（交易句柄）默认不装配（{@code shop.store.mappers.trade.enabled}）：H2 的同名交易表仍是旧结构，
 * 装上后 Mapper 冒烟会失败；S2 起随测试库一起打开。在此之前它们的语句由 {@code TradeMapperPrepareNativeTest} 预编译验证。
 */
@Configuration(proxyBeanMethods = false)
@MapperScan(basePackages = "ai.neargo.shop.store.mapper", markerInterface = ProductTableMapper.class,
        sqlSessionFactoryRef = ModuleDataSources.PRODUCT_SQL_SESSION_FACTORY,
        nameGenerator = FullyQualifiedAnnotationBeanNameGenerator.class)
@Import({StoreMapperScanConfig.Trade.class, StoreMapperScanConfig.PrintFact.class})
public class StoreMapperScanConfig {

    /** 交易各组：随 S2 起的测试库就绪后默认打开。 */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(name = "shop.store.mappers.trade.enabled", havingValue = "true")
    @MapperScan(basePackages = "ai.neargo.shop.store.mapper", markerInterface = TradeTableMapper.class,
            sqlSessionFactoryRef = ModuleDataSources.TRADE_SQL_SESSION_FACTORY,
            nameGenerator = FullyQualifiedAnnotationBeanNameGenerator.class)
    static class Trade {
    }

    /**
     * 打印事实（{@code biz_print_fact}，打印模块 M2）不等 S2：交易写入和事实同一个交易事务，表必须在。
     * 交易各组未打开时单独装这几个；打开后由上面的包扫描装，bean 名相同，不会装两次。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(name = "shop.store.mappers.trade.enabled", havingValue = "false", matchIfMissing = true)
    static class PrintFact {
        @Bean("ai.neargo.shop.store.mapper.PrintFactMappers$PrintFactMapper")
        MapperFactoryBean<PrintFactMapper> printFactMapper(
                @Qualifier(ModuleDataSources.TRADE_SQL_SESSION_FACTORY) SqlSessionFactory factory) {
            var bean = new MapperFactoryBean<>(PrintFactMapper.class);
            bean.setSqlSessionFactory(factory);
            return bean;
        }

        /** 门店销售单指定终端收款尝试（{@code ord_terminal_payment}，TDD-门店销售单指定终端收款）：同理不等 S2，与挂单同一交易事务 */
        @Bean("ai.neargo.shop.store.mapper.PaymentMappers$TerminalPaymentMapper")
        MapperFactoryBean<TerminalPaymentMapper> terminalPaymentMapper(
                @Qualifier(ModuleDataSources.TRADE_SQL_SESSION_FACTORY) SqlSessionFactory factory) {
            var bean = new MapperFactoryBean<>(TerminalPaymentMapper.class);
            bean.setSqlSessionFactory(factory);
            return bean;
        }

        /** 门店销售单终端退款尝试（{@code ord_terminal_refund}，TDD-POS统一登录与角色权限 S-7）：同上 */
        @Bean("ai.neargo.shop.store.mapper.PaymentMappers$TerminalRefundMapper")
        MapperFactoryBean<TerminalRefundMapper> terminalRefundMapper(
                @Qualifier(ModuleDataSources.TRADE_SQL_SESSION_FACTORY) SqlSessionFactory factory) {
            var bean = new MapperFactoryBean<>(TerminalRefundMapper.class);
            bean.setSqlSessionFactory(factory);
            return bean;
        }

        /** 分拣调度与团长签收共用交易库到货批次。 */
        @Bean("ai.neargo.shop.store.mapper.CommunityMappers$ArrivalBatchMapper")
        MapperFactoryBean<ArrivalBatchMapper> arrivalBatchMapper(
                @Qualifier(ModuleDataSources.TRADE_SQL_SESSION_FACTORY) SqlSessionFactory factory) {
            var bean = new MapperFactoryBean<>(ArrivalBatchMapper.class);
            bean.setSqlSessionFactory(factory);
            return bean;
        }

        /** 履约单（{@code ord_fulfillment}）：行业单每次上菜、交餐、取餐记一行，与订单状态同一交易事务 */
        @Bean("ai.neargo.shop.store.mapper.FulfillmentMappers$FulfillmentMapper")
        MapperFactoryBean<FulfillmentMapper> fulfillmentMapper(
                @Qualifier(ModuleDataSources.TRADE_SQL_SESSION_FACTORY) SqlSessionFactory factory) {
            var bean = new MapperFactoryBean<>(FulfillmentMapper.class);
            bean.setSqlSessionFactory(factory);
            return bean;
        }

        /** 待交付单元（{@code ord_fulfillment_unit}，TDD-付清后按商品种类交接）：付清时登记，同一交易事务，表必须在 */
        @Bean("ai.neargo.shop.store.mapper.FulfillmentMappers$FulfillmentUnitMapper")
        MapperFactoryBean<FulfillmentUnitMapper> fulfillmentUnitMapper(
                @Qualifier(ModuleDataSources.TRADE_SQL_SESSION_FACTORY) SqlSessionFactory factory) {
            var bean = new MapperFactoryBean<>(FulfillmentUnitMapper.class);
            bean.setSqlSessionFactory(factory);
            return bean;
        }

        /** 门店订单分帐方案与份额（{@code ord_split_plan} / {@code ord_split_share}，餐饮点餐 M9 步骤 6）：收款挂单时记份额，同一交易事务 */
        @Bean("ai.neargo.shop.store.mapper.PaymentMappers$SplitPlanMapper")
        MapperFactoryBean<SplitPlanMapper> splitPlanMapper(
                @Qualifier(ModuleDataSources.TRADE_SQL_SESSION_FACTORY) SqlSessionFactory factory) {
            var bean = new MapperFactoryBean<>(SplitPlanMapper.class);
            bean.setSqlSessionFactory(factory);
            return bean;
        }

        @Bean("ai.neargo.shop.store.mapper.PaymentMappers$SplitShareMapper")
        MapperFactoryBean<SplitShareMapper> splitShareMapper(
                @Qualifier(ModuleDataSources.TRADE_SQL_SESSION_FACTORY) SqlSessionFactory factory) {
            var bean = new MapperFactoryBean<>(SplitShareMapper.class);
            bean.setSqlSessionFactory(factory);
            return bean;
        }

        /** 计价定义（{@code ord_pricing_definition}，行业模板与门店配置）：报价与发布在同一交易事务里读写它，表必须在 */
        @Bean("ai.neargo.shop.store.mapper.QuoteMappers$PricingDefinitionMapper")
        MapperFactoryBean<PricingDefinitionMapper> pricingDefinitionMapper(
                @Qualifier(ModuleDataSources.TRADE_SQL_SESSION_FACTORY) SqlSessionFactory factory) {
            var bean = new MapperFactoryBean<>(PricingDefinitionMapper.class);
            bean.setSqlSessionFactory(factory);
            return bean;
        }
    }
}
