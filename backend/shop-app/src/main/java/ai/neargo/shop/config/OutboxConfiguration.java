package ai.neargo.shop.config;

import ai.neargo.shop.common.config.ModuleDataSources;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.event.OutboxConsumer;
import ai.neargo.shop.event.outbox.DeliveryResult;
import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.shop.event.outbox.OutboxHandler;
import ai.neargo.shop.event.outbox.OutboxRouteContribution;
import ai.neargo.shop.event.outbox.runtime.JdbcOutboxStore;
import ai.neargo.shop.event.outbox.runtime.OutboxMigrationService;
import ai.neargo.shop.event.outbox.runtime.OutboxProperties;
import ai.neargo.shop.event.outbox.runtime.OutboxRunner;
import ai.neargo.shop.event.outbox.runtime.OutboxTransactions;
import ai.neargo.shop.event.outbox.runtime.TransactionalOutboxHandler;
import ai.neargo.shop.event.outbox.runtime.UnifiedOutboxFacade;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.transaction.PlatformTransactionManager;

import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import javax.sql.DataSource;

/** Delayed registration avoids the event-bus / consumer / publisher bean cycle. */
@Configuration
@EnableConfigurationProperties(OutboxProperties.class)
public class OutboxConfiguration {
    @Bean
    UnifiedOutboxFacade unifiedOutboxFacade(ObjectMapper json) {
        return new UnifiedOutboxFacade(json);
    }

    @Bean
    SmartInitializingSingleton outboxRegistration(
            UnifiedOutboxFacade facade,
            OutboxProperties props,
            ObjectProvider<OutboxConsumer> consumers,
            ObjectProvider<OutboxHandler> workflows,
            ObjectMapper json,
            Environment env,
            @Qualifier("dataSource") DataSource platform,
            @Qualifier(ModuleDataSources.COMMON_DATA_SOURCE) ObjectProvider<DataSource> common,
            @Qualifier(ModuleDataSources.TRADE_DATA_SOURCE) ObjectProvider<DataSource> trade,
            @Qualifier(ModuleDataSources.INDUSTRY_DATA_SOURCE) ObjectProvider<DataSource> industry,
            @Qualifier(ModuleDataSources.LOGISTICS_DATA_SOURCE) ObjectProvider<DataSource> logistics,
            @Qualifier("transactionManager") PlatformTransactionManager platformTx,
            @Qualifier("invDataSource") ObjectProvider<DataSource> inventory,
            @Qualifier("invTransactionManager")
                    ObjectProvider<PlatformTransactionManager> inventoryTx,
            ObjectProvider<StoreOrderMapper> subOrders,
            ObjectProvider<PlatformTransactionManager> allTransactionManagers,
            ObjectProvider<OutboxRouteContribution> routeContributions) {
        return () -> {
            props.validate();
            facade.setMaintenance(props.isMaintenance());
            facade.setRetryPolicy(props.retryPolicy());
            var archive = new HashSet<>(props.getArchiveOnly());
            routeContributions
                    .orderedStream()
                    .forEach(c -> archive.removeAll(c.consumedArchiveRoutes()));
            facade.setArchiveOnly(archive);
            if (!props.unified("PLATFORM") && !props.unified("INVENTORY")) {
                return;
            }
            if (props.unified("INVENTORY") && !props.unified("PLATFORM")) {
                throw new IllegalStateException(
                        "Embedded inventory ingress requires unified platform source");
            }
            if (props.unified("PLATFORM")
                    && env.getProperty("shop.outbox.legacy-scan.enabled", Boolean.class, false)) {
                throw new IllegalStateException("Unified outbox cannot enable legacy-scan");
            }
            allTransactionManagers.orderedStream().forEach(OutboxTransactions::register);
            List<OutboxHandler> legacyHandlers =
                    consumers
                            .orderedStream()
                            // 通知类消费者提交后另走一路（ADR-067），不进发件箱
                            .filter(consumer -> !consumer.afterCommitOnly())
                            .map(
                                    consumer -> {
                                        if (!List.of("PLATFORM", "INVENTORY")
                                                .contains(consumer.targetSource())) {
                                            throw new IllegalStateException(
                                                    "Unknown outbox target source");
                                        }
                                        boolean inv = "INVENTORY".equals(consumer.targetSource());
                                        DataSource ds = inv ? inventory.getObject() : platform;
                                        PlatformTransactionManager tx =
                                                inv ? inventoryTx.getObject() : platformTx;
                                        return (OutboxHandler)
                                                new TransactionalOutboxHandler(
                                                        consumer,
                                                        ds,
                                                        tx,
                                                        inv
                                                                ? "inv_event_consumed"
                                                                : "sys_event_consumed");
                                    })
                            .toList();
            List<OutboxHandler> handlers = new ArrayList<>(legacyHandlers);
            workflows
                    .orderedStream()
                    .forEach(
                            handler -> {
                                if (!handler.externalWorkflow()) {
                                    throw new IllegalStateException(
                                            "Direct outbox handlers require a durable external"
                                                + " workflow");
                                }
                                handlers.add(handler);
                            });
            if (props.unified("PLATFORM")) {
                DataSource commonSource = common.getIfAvailable(() -> platform);
                if (commonSource != platform && !props.platformSameInstanceCommon()) {
                    throw new IllegalStateException("Unified PLATFORM outbox with separate common requires "
                            + "shop.outbox.sources.platform.same-instance-common=true");
                }
                List<DataSource> business = List.of(trade.getIfAvailable(() -> platform),
                        industry.getIfAvailable(() -> platform), logistics.getIfAvailable(() -> platform));
                // 公共库就是主库句柄时（同库同账号沿用主库），交易库、行业库、物流所在的服务库若另在一个库，仍要登记成发布连接：
                // 它们事务里发的事件写进主库的发件箱（81，12-03 门店单付清）。
                boolean businessElsewhere = business.stream().anyMatch(owner -> owner != platform);
                var store = commonSource == platform && !businessElsewhere
                        ? new JdbcOutboxStore(JdbcOutboxStore.Source.PLATFORM, platform, platformTx, json)
                        : JdbcOutboxStore.platformOnSameMysqlInstance(platform, commonSource, platformTx, json,
                                business);
                facade.register(store, handlers);
            }
            if (props.unified("INVENTORY")) {
                OutboxHandler bridge =
                        new OutboxHandler() {
                            public String handlerId() {
                                return "inventory-to-platform";
                            }

                            public boolean supports(String type) {
                                return true;
                            }

                            public DeliveryResult handle(OutboxEnvelope e) {
                                if (e.schemaVersion() == 1) {
                                    facade.acceptInventory(
                                            e.sourceEventNo(),
                                            e.aggregateId(),
                                            e.eventType(),
                                            e.payload(),
                                            e.occurredAt());
                                    return DeliveryResult.sent();
                                }
                                facade.accept(
                                        "PLATFORM",
                                        new OutboxEnvelope(
                                                BizKey.next(BizKey.EVENT),
                                                e.sourceSystem(),
                                                e.sourceEventNo(),
                                                e.aggregateType(),
                                                e.aggregateId(),
                                                "INV_" + e.eventType(),
                                                e.schemaVersion(),
                                                "INVENTORY:" + e.streamKey(),
                                                0,
                                                e.payload(),
                                                e.occurredAt()));
                                return DeliveryResult.sent();
                            }
                        };
                facade.register(
                        new JdbcOutboxStore(
                                JdbcOutboxStore.Source.INVENTORY,
                                inventory.getObject(),
                                inventoryTx.getObject(),
                                json),
                        List.of(bridge));
            }
            if (!props.isMaintenance()) {
                for (var store : facade.stores()) {
                    if (store.unadoptedCount() > 0) {
                        throw new IllegalStateException(
                                "Outbox source requires reviewed legacy adoption: "
                                        + store.source());
                    }
                }
            }
            facade.setExpansion(
                    new OutboxEventRoutes(
                                    json,
                                    subOrderNo -> {
                                        OrdSubOrder sub =
                                                DataScopeContext.executeWithoutScope(
                                                        () ->
                                                                subOrders
                                                                        .getObject()
                                                                        .selectOne(
                                                                                Wrappers
                                                                                        .<OrdSubOrder>
                                                                                                lambdaQuery()
                                                                                        .eq(
                                                                                                OrdSubOrder
                                                                                                        ::getStoreOrderNo,
                                                                                                subOrderNo)
                                                                                        .last(
                                                                                                "limit"
                                                                                                    + " 1")));
                                        return sub == null ? null : sub.getPayGroupNo();
                                    })
                            ::expand);
        };
    }

    @Bean
    OutboxMigrationService outboxMigrationService(
            UnifiedOutboxFacade facade, OutboxProperties props) {
        return new OutboxMigrationService(facade, props, Clock.systemUTC());
    }

    @Bean(destroyMethod = "close")
    OutboxRunner unifiedOutboxRunner(UnifiedOutboxFacade facade, OutboxProperties props) {
        return new OutboxRunner(facade, Clock.systemUTC(), props);
    }

    @Bean
    SmartLifecycle outboxLifecycle(
            OutboxRunner runner, OutboxProperties props, UnifiedOutboxFacade facade) {
        return new SmartLifecycle() {
            private boolean running;

            public void start() {
                if (props.isEnabled() && !facade.stores().isEmpty()) {
                    runner.start();
                    running = true;
                }
            }

            public void stop() {
                running = false;
                runner.close();
            }

            public boolean isRunning() {
                return running;
            }

            public int getPhase() {
                return Integer.MAX_VALUE - 100;
            }
        };
    }
}
