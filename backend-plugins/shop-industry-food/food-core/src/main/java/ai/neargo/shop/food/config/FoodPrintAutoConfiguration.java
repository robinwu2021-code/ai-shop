package ai.neargo.shop.food.config;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenTaskMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenTicketMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderComponentMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.PrintFactMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementMapper;
import ai.neargo.shop.food.mapper.FoodMappers.StationMapper;
import ai.neargo.shop.food.mapper.FoodMappers.StorePolicyMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOccupancyMapper;
import ai.neargo.shop.food.port.FoodPrintSourceFactsPortImpl;
import ai.neargo.shop.food.service.StoreOperationService;
import ai.neargo.shop.food.service.impl.FoodPrintServiceImpl;
import ai.neargo.shop.food.service.support.LinePortions;
import ai.neargo.shop.food.service.support.PrepayDiningBatches;
import ai.neargo.shop.food.service.support.TableOccupancyOperations;
import ai.neargo.shop.spi.product.CatalogPriceSourcePort;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import ai.neargo.shop.spi.user.StoreCardQueryPort;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/**
 * 餐饮接打印中心（TDD-餐饮点餐事件与旁路 P2a、P2b·K2）：开了打印中心时装配冻结服务与打印来源端口。
 * 嵌入部署时两者都和打印中心同进程；独立部署时装在餐饮服务里，网关侧经 {@code FoodPrintFactsInternalApi} 调过来
 * （所以独立部署时餐饮服务也要配 {@code shop.print.enabled=true}）。打印消费者在接请求的一侧（{@code food-web}）。
 * 不装配时受理、结帐事件照旧，打印事实表不写。
 */
@AutoConfiguration(afterName = "ai.neargo.shop.food.config.FoodAutoConfiguration")
@ConditionalOnFoodEnabled
@Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
@ConditionalOnProperty(name = "shop.print.enabled", havingValue = "true")
public class FoodPrintAutoConfiguration {
    @Bean
    FoodPrintServiceImpl foodPrintService(PrintFactMapper facts, KitchenTicketMapper tickets,
            KitchenTaskMapper tasks, StationMapper stations, OrderBatchMapper batches, OrderLineMapper lines,
            SettlementMapper settlements, CheckMapper checks, LinePortions portions, OrderComponentMapper components,
            TableOccupancyMapper occupancies, TableMapper tables,
            StorePolicyMapper policies, ObjectProvider<StoreOperationService> operations,
            ObjectProvider<TableOccupancyOperations> departures, ObjectProvider<StoreCardQueryPort> stores,
            ObjectProvider<GoodsCatalogQueryPort> goods, ObjectProvider<CatalogPriceSourcePort> markets,
            ObjectMapper json,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager industry,
            @Qualifier("transactionManager") PlatformTransactionManager main,
            @Qualifier("foodOutboxPublisher") ObjectProvider<OutboxPublisher> events) {
        var dining = new PrepayDiningBatches(batches, operations.getIfAvailable(), Clock.systemUTC())
                .withOccupancies(departures::getIfAvailable);
        return new FoodPrintServiceImpl(facts, new FoodPrintServiceImpl.Kitchen(tickets, tasks, stations),
                new FoodPrintServiceImpl.Orders(batches, lines, settlements, checks, portions, components),
                new FoodPrintServiceImpl.Places(occupancies, tables, policies, dining), stores::getIfAvailable,
                goods::getIfAvailable, markets::getIfAvailable, json, industry, main, events.getIfAvailable());
    }

    @Bean
    FoodPrintSourceFactsPortImpl foodPrintSourceFactsPort(PrintFactMapper facts) {
        return new FoodPrintSourceFactsPortImpl(facts);
    }
}
