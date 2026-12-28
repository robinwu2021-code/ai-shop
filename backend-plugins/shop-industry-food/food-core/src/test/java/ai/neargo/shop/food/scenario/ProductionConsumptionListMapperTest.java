package ai.neargo.shop.food.scenario;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.food.dto.ProductionContracts.ListQuery;
import ai.neargo.shop.food.entity.FnbKitchenTask;
import ai.neargo.shop.food.entity.FnbKitchenTicket;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbOrderLine;
import ai.neargo.shop.food.entity.FnbKitchenEvent;
import ai.neargo.shop.food.mapper.FoodMappers;
import ai.neargo.shop.food.service.impl.ProductionConsumptionServiceImpl;
import ai.neargo.shop.spi.inventory.InventoryProductionPort;
import ai.neargo.shop.spi.user.StoreCardQueryPort;
import ai.neargo.shop.spi.user.StoreDirectoryPort.StoreCard;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.mapper.MapperFactoryBean;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Real production mapper SQL + service pagination on H2, or disposable native MySQL when enabled. */
class ProductionConsumptionListMapperTest extends FoodWriteGuardFixture {
    @Test void actualSqlPagesScopeAndExclusiveDatesWithRealTotalAndUnknownFacts() {
        runner().withUserConfiguration(Mappers.class).run(c -> {
            var sql=prepare(c).sql(); tables(sql);
            for(var row:List.of(List.of("C1","2026-10-20"),List.of("C2","2026-10-21"),List.of("C3","2026-10-22"),
                    List.of("BEFORE","2026-10-19"),List.of("TO","2026-10-23"),List.of("FOREIGN_STORE","2026-10-21"),
                    List.of("DELETED","2026-10-21"),List.of("UNMARKED","2026-10-21"))) {
                source(sql,row.get(0),row.get(0).equals("FOREIGN_STORE")?"OTHER":"S",row.get(1),"SKU");
                if(!row.get(0).equals("UNMARKED")) mark(sql,row.get(0),row.get(0).equals("FOREIGN_STORE")?"OTHER":"S","BLOCKED","MATERIAL");
            }
            sql.update("UPDATE fnb_operation_receipt SET deleted=1 WHERE object_no='EV-DELETED'");
            // 别的动作、别的对象的回执同表不同类，不能混进来。
            sql.update("UPDATE fnb_operation_receipt SET object_type='QUEUE' WHERE object_no='EV-BEFORE'");
            var inventory=mock(InventoryProductionPort.class);
            var service=service(c,stores(),inventory);
            var budget = new FoodReadBudget(c.getBean("foodSqlSessionTemplate", SqlSessionTemplate.class)
                    .getConfiguration());
            var result=service.list("E","S","actor",query(2,1,null,null,null));
            assertThat(result.total()).isEqualTo(3); assertThat(result.page()).isEqualTo(2); assertThat(result.size()).isEqualTo(1);
            assertThat(result.records()).extracting(v -> v.consumptionNo()).containsExactly("C2");
            budget.verify("production date page", 9);
            var row=result.records().getFirst();
            assertThat(row.quantityEvidence()).isEqualTo("THEORETICAL_ONLY");
            assertThat(row.totalCostMinor()).isNull(); assertThat(row.costCurrency()).isNull();
            assertThat(row.lines()).hasSize(1);
            assertThat(row.lines().getFirst().itemRef()).isEqualTo("MATERIAL");
            assertThat(row.lines().getFirst().theoryQty()).isEqualByComparingTo("3");
            assertThat(row.lines().getFirst().inventoryIssuedQty()).isNull();
            assertThat(service.list("E","S","actor",query(9,1,null,null,null)).records()).isEmpty();
            assertThat(service.list("E","S","actor",query(9,1,null,null,null)).total()).isEqualTo(3);
            verifyNoInteractions(inventory);
        });
    }

    @Test void sameTimeReceiptsKeepIdOrderAndDoNotReloadSourcesPerDish() {
        runner().withUserConfiguration(Mappers.class).run(c -> {
            var sql = prepare(c).sql();
            tables(sql);
            for (int i = 0; i < 40; i++) {
                String number = "R%02d".formatted(i);
                source(sql, number, "S", "2026-10-21", "SKU");
                mark(sql, number, "S", "UNKNOWN", "MATERIAL");
            }
            var list = service(c, stores(), mock(InventoryProductionPort.class));
            var budget = new FoodReadBudget(c.getBean("foodSqlSessionTemplate", SqlSessionTemplate.class)
                    .getConfiguration());
            var page = list.list("E", "S", "actor", query(2, 20, "SKU", "MATERIAL", "UNKNOWN"));
            assertThat(page.total()).isEqualTo(40);
            assertThat(page.records()).hasSize(20).extracting(row -> row.consumptionNo())
                    .startsWith("R19", "R18").endsWith("R00");
            budget.verify("production 40 receipts page of 20 with SKU", 10);
        });
    }

    @Test void filtersFollowSkuMaterialAndStatusOfTheMark() {
        runner().withUserConfiguration(Mappers.class).run(c -> {
            var sql=prepare(c).sql(); tables(sql);
            for(String no:List.of("C1","C2","C3")) source(sql,no,"S","2026-10-21","SKU");
            sql.update("UPDATE fnb_order_line SET sku_no='SKU_B' WHERE food_line_no='L-C3'");
            mark(sql,"C1","S","UNKNOWN","MATERIAL"); mark(sql,"C2","S","CONFIRMED","MATERIAL"); mark(sql,"C3","S","UNKNOWN","CONFIRMED");
            var inventory=mock(InventoryProductionPort.class); var service=service(c,stores(),inventory);
            assertThat(service.list("E","S","actor",query(1,20,"SKU",null,null)).records())
                    .extracting(v -> v.consumptionNo()).containsExactly("C2","C1");
            assertThat(service.list("E","S","actor",query(1,20,"SKU","MATERIAL","UNKNOWN")).records())
                    .extracting(v -> v.consumptionNo()).containsExactly("C1");
            // 料号恰好叫 CONFIRMED，不能被当成状态。
            assertThat(service.list("E","S","actor",query(1,20,"SKU_B",null,"CONFIRMED")).total()).isZero();
            assertThat(service.list("E","S","actor",query(1,20,null,"MATER",null)).total()).isZero();
            verifyNoInteractions(inventory);
        });
    }

    @Test void invalidBoundsAndForeignDirectoryOwnershipFailBeforeAnyProjectionRead() {
        runner().withUserConfiguration(Mappers.class).run(c -> {
            prepare(c); // No business tables exist: invalid/auth paths must not attempt SQL at all.
            var stores=stores(); var inventory=mock(InventoryProductionPort.class); var service=service(c,stores,inventory);
            for(var q:List.of(query(0,20,null,null,null),query(1,101,null,null,null),query(1,0,null,null,null),
                    query(1,20,null,null,"INVENTED"),query(1,20," ",null,null),
                    new ListQuery(1,20,LocalDate.of(2026,1,1),LocalDate.of(2026,5,1),null,null,null),
                    new ListQuery(1,20,LocalDate.of(2026,1,1),LocalDate.of(2026,1,1),null,null,null)))
                assertThatThrownBy(() -> service.list("E","S","actor",q)).isInstanceOf(BizException.class);
            when(stores.cards(any())).thenReturn(Map.of("S",new StoreCard("S","store","FOREIGN",null,
                    "ACTIVE",true,null,null,null,null,0,0)));
            assertThatThrownBy(() -> service.list("E","S","actor",query(1,20,null,null,null)))
                    .isInstanceOf(BizException.class);
            verifyNoInteractions(inventory);
        });
    }
    private static ListQuery query(int page,int size,String sku,String item,String status) {
        return new ListQuery(page,size,LocalDate.of(2026,10,20),LocalDate.of(2026,10,23),sku,item,status);
    }
    private StoreCardQueryPort stores() {
        var port=mock(StoreCardQueryPort.class);
        when(port.cards(any())).thenReturn(Map.of("S",new StoreCard("S","store","E",null,"ACTIVE",true,null,null,null,null,0,0)));
        return port;
    }
    private ProductionConsumptionServiceImpl service(org.springframework.context.ApplicationContext c,
            StoreCardQueryPort stores,InventoryProductionPort inventory) {
        return new ProductionConsumptionServiceImpl(c.getBean(FoodMappers.OperationReceiptMapper.class),
                c.getBean(FoodMappers.OrderBatchMapper.class),c.getBean(FoodMappers.OrderLineMapper.class),
                c.getBean(FoodMappers.KitchenTicketMapper.class),c.getBean(FoodMappers.KitchenTaskMapper.class),
                c.getBean(FoodMappers.KitchenEventMapper.class),mock(FoodMappers.ConfigRevisionMapper.class),
                stores,inventory,c.getBean(ObjectMapper.class),c.getBean(PlatformTransactionManager.class));
    }
    private void tables(JdbcTemplate sql) {
        ReceiptTable.create(sql);
        create(sql,FnbKitchenEvent.class,"fnb_kitchen_event"); create(sql,FnbKitchenTask.class,"fnb_kitchen_task");
        create(sql,FnbKitchenTicket.class,"fnb_kitchen_ticket");
        create(sql,FnbOrderLine.class,"fnb_order_line"); create(sql,FnbOrderBatch.class,"fnb_order_batch");
    }
    // Only real entity column shapes are derived; production predicates/pagination are never duplicated in a test query.
    private void create(JdbcTemplate sql,Class<?> entity,String table) {
        var columns=new ArrayList<String>();
        for(Class<?> type=entity;type!=Object.class;type=type.getSuperclass()) for(var field:type.getDeclaredFields()) {
            if(Modifier.isStatic(field.getModifiers())) continue;
            String name=field.getName().replaceAll("([a-z0-9])([A-Z])","$1_$2").toLowerCase(java.util.Locale.ROOT);
            var mapped=field.getAnnotation(com.baomidou.mybatisplus.annotation.TableField.class);
            if(mapped!=null&&!mapped.value().isEmpty()) name=mapped.value();
            Class<?> value=field.getType();
            String data=name.equals("id")?"BIGINT AUTO_INCREMENT PRIMARY KEY":value==LocalDateTime.class?"TIMESTAMP":
                    value==LocalDate.class?"DATE":value==BigDecimal.class?"DECIMAL(24,6)":
                    value==Long.class||value==Integer.class?"BIGINT":
                    name.equals("frozen_request")?"MEDIUMTEXT":"VARCHAR(255)";
            columns.add(name+" "+data);
        }
        sql.execute("CREATE TABLE "+table+" ("+String.join(",",columns)+")");
    }
    private final String frozen=new ProductionFixture().batch.getFrozenRequest();
    private void mark(JdbcTemplate sql,String no,String store,String status,String item) {
        sql.update("INSERT INTO fnb_operation_receipt(entity_no,store_no,operation_no,object_type,object_no,action,request_no,"
                + "request_hash,result_json,operator_no) VALUES('E',?,?,'PRODUCTION',?,'CONSUME',?,'h',?,'A')",
                store,no,"EV-"+no,"EV-"+no,"{\"status\":\""+status+"\",\"items\":[\""+item+"\"]}");
    }
    private void source(JdbcTemplate sql,String no,String store,String date,String sku) {
        sql.update("INSERT INTO fnb_order_batch(tenant_no,entity_no,store_no,batch_no,status,business_date,frozen_request,version,deleted)"
                + " VALUES('MAIN','E',?,?,'ACCEPTED',?,?,0,0)",store,"B-"+no,LocalDate.parse(date),
                store.equals("S")?frozen:"{}");
        sql.update("INSERT INTO fnb_order_line(tenant_no,entity_no,batch_no,food_line_no,goods_no,sku_no,source_line_ref,qty,unit,version,deleted)"
                + " VALUES('MAIN','E',?,?,'GOODS',?,'LINE',2,'EA',0,0)","B-"+no,"L-"+no,sku);
        sql.update("INSERT INTO fnb_kitchen_ticket(tenant_no,entity_no,ticket_no,batch_no,kind,version,deleted) VALUES('MAIN','E',?,?,'MAKE',0,0)",
                "K-"+no,"B-"+no);
        sql.update("INSERT INTO fnb_kitchen_task(tenant_no,entity_no,task_no,ticket_no,food_line_no,station_no,route_version,task_role,qty,version,deleted)"
                + " VALUES('MAIN','E',?,?,?,'STATION',1,'MAKE',2,0,0)","T-"+no,"K-"+no,"L-"+no);
        sql.update("INSERT INTO fnb_kitchen_event(tenant_no,entity_no,event_no,task_no,event_type,qty,created_at,version,deleted)"
                + " VALUES('MAIN','E',?,?,'START',2,?,0,0)","EV-"+no,"T-"+no,LocalDate.parse(date).atTime(12,0));
    }
    private static <T> MapperFactoryBean<T> mapper(Class<T> type,SqlSessionTemplate template) {
        var bean=new MapperFactoryBean<>(type); bean.setSqlSessionTemplate(template); return bean;
    }
    @Configuration(proxyBeanMethods=false) static class Mappers {
        @Bean MapperFactoryBean<FoodMappers.OperationReceiptMapper> listOperationReceiptMapper(
                @Qualifier("foodSqlSessionTemplate") SqlSessionTemplate t) { return mapper(FoodMappers.OperationReceiptMapper.class,t); }
        @Bean MapperFactoryBean<FoodMappers.OrderBatchMapper> listOrderBatchMapper(
                @Qualifier("foodSqlSessionTemplate") SqlSessionTemplate t) { return mapper(FoodMappers.OrderBatchMapper.class,t); }
        @Bean MapperFactoryBean<FoodMappers.KitchenTicketMapper> listKitchenTicketMapper(
                @Qualifier("foodSqlSessionTemplate") SqlSessionTemplate t) { return mapper(FoodMappers.KitchenTicketMapper.class,t); }
        @Bean MapperFactoryBean<FoodMappers.KitchenTaskMapper> listKitchenTaskMapper(
                @Qualifier("foodSqlSessionTemplate") SqlSessionTemplate t) { return mapper(FoodMappers.KitchenTaskMapper.class,t); }
        @Bean MapperFactoryBean<FoodMappers.OrderLineMapper> orderLineMapper(
                @Qualifier("foodSqlSessionTemplate") SqlSessionTemplate t) { return mapper(FoodMappers.OrderLineMapper.class,t); }
        @Bean MapperFactoryBean<FoodMappers.KitchenEventMapper> serviceEventMapper(
                @Qualifier("foodSqlSessionTemplate") SqlSessionTemplate t) { return mapper(FoodMappers.KitchenEventMapper.class,t); }
    }
}
