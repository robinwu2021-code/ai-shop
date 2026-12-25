package ai.neargo.shop.food.scenario;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.times;
import static org.assertj.core.api.Assertions.tuple;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import ai.neargo.shop.food.service.support.KitchenTaskLabels;
import ai.neargo.shop.food.entity.FnbTableOccupancy;
import ai.neargo.shop.food.entity.FnbTable;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.food.entity.FnbKitchenTask;
import ai.neargo.shop.food.entity.FnbKitchenTicket;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbOrderLine;
import ai.neargo.shop.food.mapper.FoodMappers;
import ai.neargo.shop.food.service.impl.KitchenTaskServiceImpl;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.mapper.MapperFactoryBean;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/** Actual mapper JOIN and service reads; status/store/tenant filtering is executed by SQL, never mocked. */
class KitchenQueueMapperTest extends FoodWriteGuardFixture {
    private final FoodMappers.OrderComponentMapper parts=mock(FoodMappers.OrderComponentMapper.class);
    @Test void defaultQueueContainsOnlyActiveWorkWhileExplicitBatchPreservesClosedHistory() {
        runner().withUserConfiguration(Mappers.class).run(c -> {
            var f=prepare(c); var sql=f.sql();
            create(sql,FnbOrderBatch.class,"fnb_order_batch"); create(sql,FnbKitchenTicket.class,"fnb_kitchen_ticket");
            create(sql,FnbKitchenTask.class,"fnb_kitchen_task"); create(sql,FnbOrderLine.class,"fnb_order_line");
            batch(sql,"OLD","MAIN","E","S","ACCEPTED","2026-10-20 10:00:00");
            batch(sql,"NEW","MAIN","E","S","ACCEPTED","2026-10-20 11:00:00");
            batch(sql,"HISTORY","MAIN","E","S","ACCEPTED","2026-10-19 10:00:00");
            batch(sql,"OTHER_STORE","MAIN","E","OTHER","ACCEPTED","2026-10-18 10:00:00");
            batch(sql,"OTHER_ENTITY","MAIN","FOREIGN","S","ACCEPTED","2026-10-18 10:00:00");
            batch(sql,"OTHER_TENANT","FOREIGN","E","S","ACCEPTED","2026-10-18 10:00:00");
            batch(sql,"UNACCEPTED","MAIN","E","S","BOUND","2026-10-18 10:00:00");
            ticket(sql,"ORIGINAL","OLD","MAIN","E","MAKE","CLOSED");
            task(sql,"SERVED","ORIGINAL","MAIN","E","HOT","SERVED");
            task(sql,"VOIDED","ORIGINAL","MAIN","E","HOT","VOIDED");
            task(sql,"CLOSED_ACTIVE","ORIGINAL","MAIN","E","HOT","READY");
            ticket(sql,"REMAKE","OLD","MAIN","E","REMAKE","ACTIVE");
            task(sql,"REMAKE_ACTIVE","REMAKE","MAIN","E","HOT","MAKING");
            ticket(sql,"FRESH","NEW","MAIN","E","MAKE","QUEUED");
            task(sql,"NEW_HOT","FRESH","MAIN","E","HOT","HELD");
            task(sql,"NEW_COLD","FRESH","MAIN","E","COLD","QUEUED");
            task(sql,"NEW_SERVED","FRESH","MAIN","E","HOT","SERVED");
            ticket(sql,"HIST","HISTORY","MAIN","E","MAKE","CLOSED");
            task(sql,"HIST_SERVED","HIST","MAIN","E","HOT","SERVED");
            for(String name:List.of("OTHER_STORE","OTHER_ENTITY","OTHER_TENANT","UNACCEPTED")) {
                String tenant=name.equals("OTHER_TENANT")?"FOREIGN":"MAIN";
                String entity=name.equals("OTHER_ENTITY")?"FOREIGN":"E";
                ticket(sql,name,name,tenant,entity,"MAKE","QUEUED");
                task(sql,name,name,tenant,entity,"HOT","QUEUED");
            }
            // Same ticket business number in another entity must not let a local orphan task join it.
            task(sql,"CROSS_JOIN","OTHER_ENTITY","MAIN","E","HOT","QUEUED");
            task(sql,"DELETED_TASK","FRESH","MAIN","E","HOT","QUEUED");
            sql.update("UPDATE fnb_kitchen_task SET deleted=1 WHERE task_no='DELETED_TASK'");
            var mapper=c.getBean(FoodMappers.KitchenTaskMapper.class);
            // 制作任务在行业库：Mapper 只给有未完结任务的批次号；门店、接单状态与排序由出品服务回交易库过滤（见下方 queue 断言）。
            assertThat(DataScopeContext.executeWithoutScope(() -> mapper.activeTaskBatchNos("E",null)))
                    .containsExactlyInAnyOrder("OLD","NEW","OTHER_STORE","UNACCEPTED");
            assertThat(DataScopeContext.executeWithoutScope(() -> mapper.activeTaskBatchNos("E","COLD")))
                    .containsExactly("NEW");
            var events=mock(FoodMappers.KitchenEventMapper.class);
            var kitchen=new KitchenTaskServiceImpl(c.getBean(FoodMappers.OrderBatchMapper.class),
                    c.getBean(FoodMappers.OrderLineMapper.class),parts,
                    mock(FoodMappers.ConfigRevisionMapper.class),c.getBean(FoodMappers.KitchenTicketMapper.class),mapper,
                    events,mock(FoodMappers.CourseMapper.class),mock(FoodMappers.CheckMapper.class),
                    mock(FoodMappers.ReturnItemMapper.class),mock(RequestIdempotencyPort.class),c.getBean(ObjectMapper.class),c.getBean(PlatformTransactionManager.class),
                    mock(OutboxPublisher.class));
            assertThat(kitchen.queue("E","S",null,null)).extracting(t -> t.taskNo())
                    .containsExactly("REMAKE_ACTIVE","NEW_COLD","NEW_HOT");
            // 三个任务的催菜只汇总一次；没有任务、按批次读的都不查
            verify(events,times(1)).urged("E",List.of("REMAKE_ACTIVE","NEW_COLD","NEW_HOT"));
            assertThat(kitchen.queue("E","MISSING",null,null)).isEmpty();
            assertThat(kitchen.queue("E","S",null,"OLD")).allSatisfy(t -> assertThat(t.urgeCount()).isZero());
            verifyNoMoreInteractions(events);
            labels(sql,c.getBean("foodSqlSessionTemplate",SqlSessionTemplate.class),kitchen);
            assertThat(kitchen.queue("E","S","HOT",null)).extracting(t -> t.taskNo())
                    .containsExactly("REMAKE_ACTIVE","NEW_HOT");
            assertThat(kitchen.queue("E","S",null,"OLD")).extracting(t -> t.taskNo())
                    .containsExactlyInAnyOrder("SERVED","VOIDED","CLOSED_ACTIVE","REMAKE_ACTIVE");
            assertThat(kitchen.queue("E","S",null,"HISTORY")).extracting(t -> t.taskNo()).containsExactly("HIST_SERVED");
            assertThat(kitchen.queue("E","S",null,"OTHER_STORE")).isEmpty();
            assertThat(kitchen.queue("E","S",null,"OTHER_ENTITY")).isEmpty();
            assertThat(kitchen.queue("E","S",null,"OTHER_TENANT")).isEmpty();
        });
    }
    /** 套餐的任务带这一站做的那样与同一份的菜，组成行一次查齐；其余任务不带。 */
    private void bundle(JdbcTemplate sql,KitchenTaskServiceImpl kitchen) {
        var wing=new ai.neargo.shop.food.entity.FnbOrderComponent();
        wing.setComponentNo("CW");wing.setComponentKind("BUNDLE_ADD");wing.setSkuNo("WING");wing.setQty(new BigDecimal("6"));
        wing.setFoodLineNo(sql.queryForObject("SELECT food_line_no FROM fnb_kitchen_task WHERE task_no='NEW_HOT'",String.class));
        String old=sql.queryForObject("SELECT display_snapshot FROM fnb_order_line WHERE food_line_no=?",String.class,wing.getFoodLineNo());
        BigDecimal qty=sql.queryForObject("SELECT qty FROM fnb_order_line WHERE food_line_no=?",BigDecimal.class,wing.getFoodLineNo());
        sql.update("UPDATE fnb_order_line SET qty=2,display_snapshot='{\"selections\":[{}],\"options\":[\"少辣\",\"鸡翅 ×3\"],\"bundle\":"
                +"[{\"skuNo\":\"WING\",\"name\":\"鸡翅\",\"qty\":3},{\"skuNo\":\"TEA\",\"name\":\"红茶\",\"qty\":1}]}' WHERE food_line_no=?",wing.getFoodLineNo());
        sql.update("UPDATE fnb_kitchen_task SET component_no='CW',qty=6 WHERE task_no='NEW_HOT'");
        clearInvocations(parts);when(parts.selectList(any())).thenReturn(List.of(wing));
        var queue=kitchen.queue("E","S",null,null);
        verify(parts,times(1)).selectList(any());
        var hot=queue.stream().filter(t -> t.taskNo().equals("NEW_HOT")).findFirst().orElseThrow();
        assertThat(hot.componentTitle()).isEqualTo("鸡翅");assertThat(hot.componentOptionText()).isEqualTo("少辣");
        assertThat(hot.bundleItems()).containsExactly("鸡翅","鸡翅","鸡翅","红茶");assertThat(hot.bundleQty()).isEqualByComparingTo("2");
        assertThat(hot.title()).isEqualTo("宫保鸡丁");assertThat(hot.optionText()).isEqualTo("少辣、鸡翅 ×3");
        // 重做一个也算一份套餐
        sql.update("UPDATE fnb_kitchen_task SET qty=1 WHERE task_no='NEW_HOT'");
        assertThat(kitchen.queue("E","S",null,null)).filteredOn(t -> t.taskNo().equals("NEW_HOT"))
                .allSatisfy(t -> assertThat(t.bundleQty()).isEqualByComparingTo("1"));
        assertThat(queue).filteredOn(t -> !t.taskNo().equals("NEW_HOT")).isNotEmpty().allSatisfy(t -> {
            assertThat(t.componentTitle()).isNull();assertThat(new ObjectMapper().writeValueAsString(t)).doesNotContain("bundle","componentTitle");
        });
        sql.update("UPDATE fnb_order_line SET qty=?,display_snapshot=? WHERE food_line_no=?",qty,old,wing.getFoodLineNo());
        sql.update("UPDATE fnb_kitchen_task SET component_no=NULL WHERE task_no='NEW_HOT'");
    }
    /** 厨显队列带菜名、规格、选项、桌号：先付批次按记的桌，后付按占用；目录不通时只少名称。 */
    private void labels(JdbcTemplate sql,SqlSessionTemplate template,KitchenTaskServiceImpl kitchen) {
        create(sql,FnbTable.class,"fnb_table"); create(sql,FnbTableOccupancy.class,"fnb_table_occupancy");
        for(var type:List.of(FoodMappers.TableMapper.class,FoodMappers.TableOccupancyMapper.class))
            if(!template.getConfiguration().hasMapper(type)) template.getConfiguration().addMapper(type);
        sql.update("INSERT INTO fnb_table(tenant_no,entity_no,store_no,table_no,code,deleted,version) "
                +"VALUES('MAIN','E','S','T1','5',0,0),('MAIN','E','S','T2','8',0,0)");
        sql.update("INSERT INTO fnb_table_occupancy(tenant_no,entity_no,occupancy_no,table_no,check_no,deleted,version) "
                +"VALUES('MAIN','E','O1','T1','C1',0,0)");
        sql.update("UPDATE fnb_order_batch SET check_no='C1' WHERE batch_no='OLD'");
        sql.update("UPDATE fnb_order_batch SET table_no='T2' WHERE batch_no='NEW'");
        sql.update("UPDATE fnb_order_line SET goods_no='G1',sku_no='S1',display_snapshot='{\"options\":[\"少辣\"]}'");
        var goods=mock(GoodsCatalogQueryPort.class);
        when(goods.getGoodsBatch("E","S",List.of("G1"))).thenReturn(List.of(
                new GoodsCatalogQueryPort.GoodsSummary("G1","E","S","宫保鸡丁",null,true,"OK",1)));
        when(goods.getGoods("E","S","G1")).thenReturn(new GoodsCatalogQueryPort.GoodsFact("G1","E","S","宫保鸡丁",null,
                true,"OK",1,List.of(new GoodsCatalogQueryPort.SkuFact("S1","大份",1))));
        var beans=new DefaultListableBeanFactory();
        beans.registerSingleton("labels",new KitchenTaskLabels(template.getMapper(FoodMappers.TableOccupancyMapper.class),
                template.getMapper(FoodMappers.TableMapper.class),() -> goods));
        kitchen.configureLabels(beans.getBeanProvider(KitchenTaskLabels.class));
        assertThat(kitchen.queue("E","S",null,null))
                .extracting(t -> t.taskNo(),t -> t.title(),t -> t.specText(),t -> t.optionText(),t -> t.tableLabel())
                .containsExactly(tuple("REMAKE_ACTIVE","宫保鸡丁","大份","少辣","5"),
                        tuple("NEW_COLD","宫保鸡丁","大份","少辣","8"),tuple("NEW_HOT","宫保鸡丁","大份","少辣","8"));
        // 三条任务同一道菜：目录只各问一次
        verify(goods,times(1)).getGoods("E","S","G1");
        bundle(sql,kitchen);
        when(goods.getGoodsBatch("E","S",List.of("G1"))).thenThrow(new IllegalStateException("down"));
        assertThat(kitchen.queue("E","S",null,null)).extracting(t -> t.title(),t -> t.tableLabel())
                .containsExactly(tuple(null,"5"),tuple(null,"8"),tuple(null,"8"));
        // 退菜、核销按批次查，不带也不去问目录
        assertThat(kitchen.queue("E","S",null,"NEW")).allSatisfy(t -> assertThat(t.tableLabel()).isNull());
    }
    // Only persistence columns are derived; the fixture contains no replica of the production JOIN/filter.
    private void create(JdbcTemplate sql,Class<?> entity,String table) {
        var columns=new ArrayList<String>();
        for(Class<?> type=entity; type!=Object.class; type=type.getSuperclass()) for(var field:type.getDeclaredFields()) {
            if(Modifier.isStatic(field.getModifiers())) continue;
            String name=field.getName().replaceAll("([a-z0-9])([A-Z])","$1_$2").toLowerCase(java.util.Locale.ROOT);
            Class<?> value=field.getType();
            String data=name.equals("id")?"BIGINT AUTO_INCREMENT PRIMARY KEY":value==LocalDateTime.class?"TIMESTAMP":
                    value==LocalDate.class?"DATE":value==BigDecimal.class?"DECIMAL(24,6)":
                    value==Long.class||value==Integer.class?"BIGINT":"VARCHAR(255)";
            columns.add(name+" "+data);
        }
        sql.execute("CREATE TABLE "+table+" ("+String.join(",",columns)+")");
    }
    private void batch(JdbcTemplate sql,String number,String tenant,String entity,String store,String status,String at) {
        sql.update("INSERT INTO fnb_order_batch(tenant_no,entity_no,store_no,batch_no,status,accepted_at,deleted,version) VALUES(?,?,?,?,?,?,0,0)",
                tenant,entity,store,number,status,LocalDateTime.parse(at.replace(' ','T')));
    }
    private void ticket(JdbcTemplate sql,String number,String batch,String tenant,String entity,String kind,String status) {
        sql.update("INSERT INTO fnb_kitchen_ticket(tenant_no,entity_no,ticket_no,batch_no,kind,status,deleted,version) VALUES(?,?,?,?,?,?,0,0)",
                tenant,entity,number,batch,kind,status);
    }
    private void task(JdbcTemplate sql,String number,String ticket,String tenant,String entity,String station,String status) {
        sql.update("INSERT INTO fnb_order_line(tenant_no,entity_no,food_line_no,deleted,version) VALUES(?,?,?,0,0)",tenant,entity,number);
        sql.update("INSERT INTO fnb_kitchen_task(tenant_no,entity_no,task_no,ticket_no,food_line_no,station_no,status,task_role,"
                +"route_version,qty,making_qty,ready_qty,served_qty,void_qty,created_at,deleted,version) "
                +"VALUES(?,?,?,?,?,?,?,'MAKE',1,1,0,0,0,0,'2026-10-20 12:00:00',0,0)",tenant,entity,number,ticket,number,station,status);
    }
    private static <T> MapperFactoryBean<T> mapper(Class<T> type,SqlSessionTemplate template) {
        var bean=new MapperFactoryBean<>(type);bean.setSqlSessionTemplate(template);return bean;
    }
    @Configuration(proxyBeanMethods=false) static class Mappers {
        @Bean MapperFactoryBean<FoodMappers.KitchenTaskMapper> kitchenTaskMapper(@Qualifier("foodSqlSessionTemplate") SqlSessionTemplate t) { return mapper(FoodMappers.KitchenTaskMapper.class,t); }
        @Bean MapperFactoryBean<FoodMappers.KitchenTicketMapper> kitchenTicketMapper(@Qualifier("foodSqlSessionTemplate") SqlSessionTemplate t) { return mapper(FoodMappers.KitchenTicketMapper.class,t); }
        @Bean MapperFactoryBean<FoodMappers.OrderBatchMapper> orderBatchMapper(@Qualifier("foodSqlSessionTemplate") SqlSessionTemplate t) { return mapper(FoodMappers.OrderBatchMapper.class,t); }
        @Bean MapperFactoryBean<FoodMappers.OrderLineMapper> orderLineMapper(@Qualifier("foodSqlSessionTemplate") SqlSessionTemplate t) { return mapper(FoodMappers.OrderLineMapper.class,t); }
    }
}
