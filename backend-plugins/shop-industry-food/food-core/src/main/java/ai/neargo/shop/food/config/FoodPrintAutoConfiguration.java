package ai.neargo.shop.food.config;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenTaskMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenTicketMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.PrintFactMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementMapper;
import ai.neargo.shop.food.mapper.FoodMappers.StationMapper;
import ai.neargo.shop.food.mapper.FoodMappers.StorePolicyMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOccupancyMapper;
import ai.neargo.shop.food.port.FoodPrintSourceFactsPortImpl;
import ai.neargo.shop.food.service.impl.FoodPrintServiceImpl;
import ai.neargo.shop.food.service.support.FoodPrintConsumer;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import ai.neargo.shop.spi.user.StoreCardQueryPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/**
 * 餐饮接打印中心（TDD-餐饮点餐事件与旁路 P2a）。只在嵌入部署、开了打印中心时装配：打印来源端口要与打印中心同进程，
 * 独立部署要等打印中心出远程门面（P2b，K2）。不装配时受理、结帐事件照旧，打印事实表不写。
 */
@AutoConfiguration(afterName = "ai.neargo.shop.food.config.FoodAutoConfiguration")
@ConditionalOnFoodEnabled
@Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
@ConditionalOnProperty(prefix = "shop.food", name = "deployment", havingValue = "embedded", matchIfMissing = true)
@ConditionalOnProperty(name = "shop.print.enabled", havingValue = "true")
public class FoodPrintAutoConfiguration {
    @Bean
    FoodPrintServiceImpl foodPrintService(PrintFactMapper facts, KitchenTicketMapper tickets,
            KitchenTaskMapper tasks, StationMapper stations, OrderBatchMapper batches, OrderLineMapper lines,
            SettlementMapper settlements, TableOccupancyMapper occupancies, TableMapper tables,
            StorePolicyMapper policies, ObjectProvider<StoreCardQueryPort> stores,
            ObjectProvider<GoodsCatalogQueryPort> goods, ObjectMapper json,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager industry,
            @Qualifier("transactionManager") PlatformTransactionManager main,
            @Qualifier("foodOutboxPublisher") ObjectProvider<OutboxPublisher> events) {
        return new FoodPrintServiceImpl(facts, new FoodPrintServiceImpl.Kitchen(tickets, tasks, stations),
                new FoodPrintServiceImpl.Orders(batches, lines, settlements),
                new FoodPrintServiceImpl.Places(occupancies, tables, policies), stores::getIfAvailable,
                goods::getIfAvailable, json, industry, main, events.getIfAvailable());
    }

    @Bean
    FoodPrintSourceFactsPortImpl foodPrintSourceFactsPort(PrintFactMapper facts) {
        return new FoodPrintSourceFactsPortImpl(facts);
    }

    @Bean
    FoodPrintConsumer foodPrintConsumer(FoodPrintServiceImpl prints, ObjectMapper json) {
        return new FoodPrintConsumer(prints, json);
    }
}
