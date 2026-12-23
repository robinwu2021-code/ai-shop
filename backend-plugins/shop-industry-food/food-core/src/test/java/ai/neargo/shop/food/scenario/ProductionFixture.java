package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.food.dto.*;
import ai.neargo.shop.food.dto.CheckCollaborationContracts.*;
import ai.neargo.shop.food.dto.BusinessReturnApprovalContracts.*;
import ai.neargo.shop.food.dto.ProductionContracts.*;
import ai.neargo.shop.food.entity.*;
import ai.neargo.shop.food.mapper.FoodBusinessOperationsMapper;
import ai.neargo.shop.food.mapper.FoodIndustryOperationsMapper;
import ai.neargo.shop.food.mapper.FoodMappers.*;
import ai.neargo.shop.food.mapper.FoodReturnAmendmentMapper;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import ai.neargo.shop.food.service.support.TableOccupancyOperations;
import ai.neargo.shop.food.service.CheckBusinessGuardService;
import ai.neargo.shop.food.service.CheckCartService;
import ai.neargo.shop.food.service.DiningSessionService;
import ai.neargo.shop.food.service.impl.CheckCollaborationServiceImpl;
import ai.neargo.shop.food.service.FoodMaintenanceService.Report;
import ai.neargo.shop.food.service.impl.BusinessReturnApprovalServiceImpl;
import ai.neargo.shop.food.service.impl.ProductionConsumptionServiceImpl;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.inventory.InventoryProductionPort;
import ai.neargo.shop.spi.inventory.InventoryProductionPort.*;
import ai.neargo.shop.spi.inventory.InventoryReservationPort;
import ai.neargo.shop.spi.trade.IndustryAmendmentSourcePort;
import ai.neargo.shop.spi.trade.IndustryOrderAmendmentPort;
import ai.neargo.shop.spi.trade.IndustryFulfillmentPort.Reference;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import ai.neargo.shop.spi.trade.PricingSourceRef;
import ai.neargo.shop.spi.user.StoreCardQueryPort;
import ai.neargo.shop.spi.user.StoreDirectoryPort.StoreCard;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;


/** 真实的冻结内容与料单、真实的回执表；库存服务是记得自己开过什么单的替身。 */
final class ProductionFixture {
    static final String HASH = "a".repeat(64);
    final ObjectMapper json = new ObjectMapper();
    final AtomicReference<FnbKitchenEvent> created = new AtomicReference<>();
    final List<FnbKitchenEvent> createdEvents = new ArrayList<>();
    /** 这个任务已经提交的开做事件，按编号先后。 */
    final List<FnbKitchenEvent> started = new ArrayList<>();
    final List<String> publishedEvents = new ArrayList<>();
    final AtomicReference<Command> command = new AtomicReference<>();
    final InventoryProductionPort inventory = mock(InventoryProductionPort.class);
    final ProductionConsumptionServiceImpl service;
    final KitchenEventMapper events = mock(KitchenEventMapper.class);
    final OrderBatchMapper batches = mock(OrderBatchMapper.class);
    final FnbOrderBatch batch = new FnbOrderBatch();
    final JdbcTemplate db;
    final OperationReceiptMapper receipts;
    /** 库存服务记下的那张单；没有就是还没扣。 */
    final AtomicReference<Receipt> posted = new AtomicReference<>();
    ProductionFixture() { this("2", "3"); }

    /** @param servings 这道菜的份数；@param planned 整行的计划用料（KG） */
    ProductionFixture(String servings, String planned) {
        when(events.selectOne(any())).thenAnswer(i -> created.get());
        when(events.selectList(any())).thenAnswer(i -> started.stream()
                .filter(event -> event.getId() < created.get().getId()).toList());
        when(events.insert(any(FnbKitchenEvent.class))).thenAnswer(i -> { created.set(i.getArgument(0)); createdEvents.add(created.get()); return 1; });
        var task = new FnbKitchenTask();
        task.setEntityNo("E"); task.setTaskNo("TASK"); task.setTicketNo("TICKET"); task.setFoodLineNo("FL"); task.setStationNo("STATION"); task.setRouteVersion(1L); task.setTaskRole("MAKE"); task.setQty(new BigDecimal(servings)); task.setVersion(0L);
        var tasks = mock(KitchenTaskMapper.class);
        when(tasks.selectOne(any())).thenReturn(task);
        when(tasks.updateById(any(FnbKitchenTask.class))).thenAnswer(i -> { task.setVersion(task.getVersion()+1); return 1; });
        var ticket = new FnbKitchenTicket(); ticket.setBatchNo("B1"); ticket.setKind("MAKE");
        var tickets = mock(KitchenTicketMapper.class); when(tickets.selectOne(any())).thenReturn(ticket);
        var facts = frozenFacts();
        var scope = new InventoryReservationPort.Scope("MAIN","E","B1");
        var branches = List.of(new ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Branch(facts.payload().units().getFirst().componentRef(),"FULFILL","S","RECIPE_MATERIAL",new BigDecimal(servings),"EA",List.of(new ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Leaf("LEAF","MATERIAL",new BigDecimal(planned),"KG",HASH)),"RECIPE_REV"));
        var unhashed = new ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Plan(scope,"PLAN",null,branches);
        var plan = new ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Plan(scope,"PLAN",ai.neargo.shop.spi.inventory.InventoryDemandPlanFacts.hash(unhashed),branches);
        batch.setEntityNo("E"); batch.setStoreNo("S"); batch.setBatchNo("B1"); batch.setStatus("ACCEPTED");
        batch.setFrozenRequest(json.writeValueAsString(Map.of("facts",facts,"kitchenRoutes",new ai.neargo.shop.food.dto.KitchenContracts.FrozenRoutes(List.of(new ai.neargo.shop.food.dto.KitchenContracts.FrozenRoute("SKU","STATION","MAKE",1,"ROUTE_REV",HASH))),"inventoryPlan",plan)));
        when(batches.selectOne(any())).thenReturn(batch);
        var line = new FnbOrderLine(); line.setEntityNo("E"); line.setBatchNo("B1"); line.setFoodLineNo("FL"); line.setGoodsNo("GOODS"); line.setSkuNo("SKU"); line.setSourceLineRef("LINE"); line.setQty(new BigDecimal("2")); line.setUnit("EA");
        var lines = mock(OrderLineMapper.class); when(lines.selectOne(any())).thenReturn(line);
        var stores = mock(StoreCardQueryPort.class); when(stores.cards(any())).thenReturn(Map.of("S",new StoreCard("S","Store","E",null,"ACTIVE",true,null,null,null,null,0,0)));
        when(inventory.query(any())).thenAnswer(i -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            Command c = i.getArgument(0);
            return posted.get() == null
                    ? new Receipt(c.eventNo(), ProductionConsumptionServiceImpl.fingerprint(c), "ABSENT", null, List.of(), null, null)
                    : posted.get();
        });
        when(inventory.consume(any())).thenAnswer(i -> {
            if (i.getArgument(0) == null) return null; // 用例改写这个替身时，Mockito 会先空调一次
            command.set(i.getArgument(0));
            posted.set(receipt("CONFIRMED"));
            return posted.get();
        });
        var ds = new DriverManagerDataSource("jdbc:h2:mem:production_"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1","sa","");
        db = new JdbcTemplate(ds);
        ReceiptTable.create(db);
        receipts = receipts(ds);
        service = new ProductionConsumptionServiceImpl(receipts,batches,lines,tickets,tasks,events,mock(ConfigRevisionMapper.class),stores,
                new ai.neargo.shop.food.port.FoodProductionInventoryRouter(() -> inventory),json,new DataSourceTransactionManager(ds));
        var outbox = mock(ai.neargo.shop.event.outbox.OutboxPublisher.class);
        when(outbox.publish(any(),any())).thenAnswer(i -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            publishedEvents.add(created.get().getEventNo()); return null;
        });
        service.setOutbox(outbox);
    }
    DiningPriceFacts frozenFacts() {
        var selected = new OrderLineInput("LINE","MENU","ITEM","MR","GOODS","SKU",new BigDecimal("2"),null,null,List.of(),List.of());
        var cart = new CartVO("CART","S",null,null,null,"OPEN","H5","PICKUP",null,1L,List.of(selected));
        var menu = new CatalogMenuVO("MENU","MR",1L,"Menu",0,null,List.of());
        var item = new CatalogItemVO("MENU","ITEM","CATEGORY","Category","GOODS","Dish",null,new DishVO("GOODS","SINGLE",0,null,new MeasurementPolicy("EA","COUNT",0,null),0,0),List.of(),List.of(new CatalogSkuVO("SKU",null,null,100L,"CNY","KNOWN",10,"KNOWN",true,false,null,true,false,null)));
        var catalog = new CatalogVO("S","H5","PICKUP",null,List.of(menu),List.of(item));
        var offer = new ai.neargo.shop.spi.product.DishOfferQueryPort.Offer("SKU","GOODS","E","S",100L,"CNY","KNOWN",10,"KNOWN",true);
        var units = ai.neargo.shop.food.policy.DiningPriceSourcePolicy.compose(cart,catalog,Map.of("SKU",offer),json);
        var payload = new DiningPriceFacts.Payload("E",null,cart,List.of(new DiningPriceFacts.MenuRef("MENU","MR",1,HASH,List.of())),List.of(new ai.neargo.shop.spi.product.GoodsCatalogQueryPort.SkuIdentityFact("SKU","GOODS","E","S",0)),List.of(offer),List.of(new DiningPriceFacts.Restriction("SKU",false,null,true,List.of())),units,new DiningPriceFacts.Composition(List.of(menu),List.of(item)),"CNY",200L);
        return new DiningPriceFacts(1,payload,ai.neargo.shop.common.pricing.PricingSnapshotHash.of(payload));
    }

    /** 一道菜开始制作、扣料已由库存服务确认。 */
    static ProductionFixture confirmed() {
        var f = new ProductionFixture();
        f.event("START", "2");
        assertThat(f.service.consume("E", "S", "A", "EVENT").status()).isEqualTo("CONFIRMED");
        clearInvocations(f.inventory);
        return f;
    }
    void event(String action, String qty) {
        var event = new FnbKitchenEvent();
        event.setEntityNo("E"); event.setEventNo("EVENT"); event.setTaskNo("TASK"); event.setAction(action);
        event.setQty(new BigDecimal(qty)); event.setCreatedAt(LocalDateTime.of(2026, 10, 25, 0, 0));
        created.set(event);
    }
    /** 再开做一次：上一次的扣料已经结束，库存服务还没见过这一次。 */
    void start(String qty) {
        event("START", qty);
        created.get().setId(started.size() + 1L);
        created.get().setEventNo("START" + created.get().getId());
        started.add(created.get());
        posted.set(null);
    }
    Receipt receipt(String status) {
        var c = command.get();
        var quantity = c.lines().getFirst().quantity();
        return new Receipt(c.eventNo(), ProductionConsumptionServiceImpl.fingerprint(c), status, "DOC", c.lines(), null, null,
                List.of(new IssuedLine("LEAF", "MATERIAL", quantity, "KG", "DOC", "LEDGER", null, null, null, "UNKNOWN")));
    }
    ai.neargo.shop.food.service.support.ProductionMarks.Mark mark() {
        var rows = db.queryForList("SELECT result_json FROM fnb_operation_receipt", String.class);
        return rows.isEmpty() ? null
                : json.readValue(rows.getFirst(), ai.neargo.shop.food.service.support.ProductionMarks.Mark.class);
    }
    String status() {
        var mark = mark();
        return mark == null ? null : mark.status();
    }
    /** 真实的回执 Mapper，跑在给定的库上。 */
    static OperationReceiptMapper receipts(javax.sql.DataSource source) {
        try {
            var factory = new com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean();
            factory.setDataSource(source);
            var configuration = new com.baomidou.mybatisplus.core.MybatisConfiguration();
            configuration.setMapUnderscoreToCamelCase(true);
            factory.setConfiguration(configuration);
            factory.setGlobalConfig(new com.baomidou.mybatisplus.core.config.GlobalConfig()
                    .setBanner(false).setMetaObjectHandler(new ai.neargo.shop.common.AuditMetaObjectHandler()));
            var built = factory.getObject();
            built.getConfiguration().addMapper(OperationReceiptMapper.class);
            return new org.mybatis.spring.SqlSessionTemplate(built).getMapper(OperationReceiptMapper.class);
        } catch (Exception failed) {
            throw new IllegalStateException(failed);
        }
    }
}
