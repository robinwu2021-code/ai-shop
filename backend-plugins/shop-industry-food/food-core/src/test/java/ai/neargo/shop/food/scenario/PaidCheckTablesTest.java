package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.food.dto.KitchenContracts.CourseActionReq;
import ai.neargo.shop.food.dto.KitchenContracts.CourseReq;
import ai.neargo.shop.food.dto.KitchenContracts.LossRemakeReq;
import ai.neargo.shop.food.dto.KitchenContracts.TaskActionReq;
import ai.neargo.shop.food.entity.FnbCheck;
import ai.neargo.shop.food.entity.FnbLineGift;
import ai.neargo.shop.food.entity.FnbOrderException;
import ai.neargo.shop.food.entity.FnbReturn;
import ai.neargo.shop.food.entity.FnbReturnItem;
import ai.neargo.shop.food.entity.FnbTable;
import ai.neargo.shop.food.entity.FnbTableArea;
import ai.neargo.shop.food.entity.FnbTableOccupancy;
import ai.neargo.shop.food.mapper.FoodIndustryOperationsMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.LineGiftMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderExceptionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLinePortionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableAreaMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOccupancyMapper;
import ai.neargo.shop.food.service.support.LinePortions;
import ai.neargo.shop.food.service.support.OrderExceptionRecords;
import ai.neargo.shop.food.service.support.PaidCheckTables;
import ai.neargo.shop.food.service.support.TableOccupancyOperations;
import ai.neargo.shop.food.service.support.UnfinishedDishes;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/** 付清后桌子等菜上完再转待清（TDD-餐饮付清后等菜上完再清台）：真实的出品服务、桌台操作与归属查询，表在 H2。 */
class PaidCheckTablesTest extends FoodWriteGuardFixture {
    private record Room(KitchenLifecycleAcceptanceTest.Kitchen kitchen, PaidCheckTables paid, CheckMapper checks,
            JdbcTemplate db) {
        void seat(String table, String check) {
            db.update("INSERT INTO fnb_table(tenant_no,entity_no,store_no,table_no,code,area_no,status,turnover_state,"
                    + "version,deleted) VALUES('MAIN','E','S',?,?,'AREA','ACTIVE','IN_USE',0,0)", table, table);
            db.update("INSERT INTO fnb_table_occupancy(tenant_no,entity_no,occupancy_no,table_no,check_no,source_kind,"
                    + "started_at,version,deleted) VALUES('MAIN','E',?,?,?,'CHECK',CURRENT_TIMESTAMP,0,0)",
                    "OCC" + table, table, check);
        }

        void status(String check, String status) {
            db.update("UPDATE fnb_check SET status=?,service_state='OPEN' WHERE check_no=?", status, check);
        }

        /** 一道菜，一个制作任务；{@code state} 为空是还没进厨房 */
        void dish(String batch, String line, String course, String state) {
            kitchen.line(line, batch, null, course);
            if (state == null) return;
            String made = "READY".equals(state) || "SERVED".equals(state) ? "1" : "0";
            kitchen.task("T" + line, "K" + batch, line, "MAKE", state, "1", made, made, "SERVED".equals(state) ? "1" : "0");
        }

        void batch(String batch, String check) {
            kitchen.batch(batch, check, "S", "ACCEPTED");
            kitchen.ticket("K" + batch, batch);
        }

        void act(String line, String action) {
            long version = db.queryForObject("SELECT version FROM fnb_kitchen_task WHERE task_no=?", Long.class, "T" + line);
            kitchen.service().act("E", "S", "A", "T" + line, new TaskActionReq(version, action, BigDecimal.ONE, "test"),
                    action + line);
        }

        String turnover(String table) {
            return db.queryForObject("SELECT turnover_state FROM fnb_table WHERE table_no=?", String.class, table);
        }

        boolean releasable(String check) {
            return paid.releasable(checks.selectOne(Wrappers.<FnbCheck>lambdaQuery().eq(FnbCheck::getCheckNo, check)));
        }

        void portion(String no, String batch, String line, String check, int qty) {
            db.update("INSERT INTO fnb_order_line_portion(entity_no,store_no,portion_no,batch_no,food_line_no,check_no,qty,"
                    + "line_amount,currency,status) VALUES('E','S',?,?,?,?,?,100,'TWD','ACTIVE')", no, batch, line, check, qty);
        }

        void approvedReturn(String no, String batch, String snapshot) {
            db.update("INSERT INTO fnb_return(tenant_no,entity_no,store_no,return_no,batch_no,status,kitchen_status,"
                    + "request_snapshot,version,deleted) VALUES('MAIN','E','S',?,?,'APPROVED','HANDLED',?,0,0)", no, batch,
                    snapshot);
        }
    }

    private void room(Consumer<Room> test) {
        // 只给一条连接：上菜、退菜后看桌子能不能转待清，不能握着一条又去要第二条
        runner().withPropertyValues("spring.datasource.hikari.maximum-pool-size=1",
                "spring.datasource.hikari.connection-timeout=1000")
                .withUserConfiguration(KitchenLifecycleAcceptanceTest.Mappers.class).run(c -> {
            var kitchen = new KitchenLifecycleAcceptanceTest().kitchen(c);
            var db = kitchen.sql();
            for (var type : new Class<?>[] {FnbTable.class, FnbTableArea.class, FnbTableOccupancy.class, FnbReturn.class,
                    FnbReturnItem.class, FnbLineGift.class, FnbOrderException.class})
                KitchenLifecycleAcceptanceTest.table(db, type,
                        type.getAnnotation(com.baomidou.mybatisplus.annotation.TableName.class).value());
            PortionTable.create(db);
            db.execute("CREATE TABLE fnb_check_batch_membership(tenant_no VARCHAR(32) DEFAULT 'MAIN',entity_no VARCHAR(32),"
                    + "batch_no VARCHAR(32),check_no VARCHAR(32),detached_at DATETIME(3),deleted INT DEFAULT 0)");
            db.execute("CREATE TABLE fnb_check_line_membership(tenant_no VARCHAR(32) DEFAULT 'MAIN',entity_no VARCHAR(32),"
                    + "store_no VARCHAR(32),active_line_no VARCHAR(32),check_no VARCHAR(32),batch_no VARCHAR(32),"
                    + "deleted INT DEFAULT 0)");
            db.update("UPDATE fnb_check SET service_state='OPEN'");
            db.update("INSERT INTO fnb_table_area(tenant_no,entity_no,store_no,area_no,status,version,deleted) "
                    + "VALUES('MAIN','E','S','AREA','ACTIVE',0,0)");
            var template = c.getBean("foodSqlSessionTemplate", SqlSessionTemplate.class);
            var manager = c.getBean(PlatformTransactionManager.class);
            var json = new ObjectMapper();
            var industry = new FoodIndustryOperationsMapper(db.getDataSource());
            var tables = new TableOccupancyOperations(mapper(template, TableAreaMapper.class),
                    mapper(template, TableMapper.class), mapper(template, TableOccupancyMapper.class), null, null, industry,
                    manager, json, (entity, store, table, actor) -> db.queryForObject("SELECT 1", Integer.class));
            OutboxPublisher silent = (event, options) -> null;
            var checks = c.getBean(CheckMapper.class);
            var paid = new PaidCheckTables(checks, c.getBean(OrderLineMapper.class),
                    new UnfinishedDishes(checks, industry, c.getBean(ReturnItemMapper.class),
                    new LinePortions(mapper(template, OrderLinePortionMapper.class), mapper(template, LineGiftMapper.class),
                            mapper(template, ReturnMapper.class), json),
                    new OrderExceptionRecords(mapper(template, OrderExceptionMapper.class), c.getBean(OrderBatchMapper.class),
                            silent, json, Clock.systemUTC(), manager)), tables);
            var beans = new DefaultListableBeanFactory();
            beans.registerSingleton("paid", paid);
            kitchen.service().configurePaidTables(beans.getBeanProvider(PaidCheckTables.class));
            test.accept(new Room(kitchen, paid, checks, db));
        });
    }

    private static <T> T mapper(SqlSessionTemplate template, Class<T> type) {
        if (!template.getConfiguration().hasMapper(type)) template.getConfiguration().addMapper(type);
        return template.getMapper(type);
    }

    /** 付清时还有一道没上：桌子留着；上完最后一道当场转待清，几张桌一起转，结束时间是这时不是付清时 */
    @Test
    void theLastDishServedFreesEveryTableOfThePaidCheck() {
        room(r -> {
            r.seat("T1", "C1");
            r.seat("T2", "C1");
            r.batch("B1", "C1");
            r.dish("B1", "L1", null, "SERVED");
            r.dish("B1", "L2", null, "READY");
            assertThat(r.releasable("C1")).as("还没付清").isFalse();
            r.status("C1", "CLOSED");
            assertThat(r.releasable("C1")).isFalse();

            r.act("L2", "SERVE");
            assertThat(r.turnover("T1")).isEqualTo("TO_CLEAN");
            assertThat(r.turnover("T2")).isEqualTo("TO_CLEAN");
            assertThat(r.db().queryForList("SELECT end_reason FROM fnb_table_occupancy WHERE ended_at IS NOT NULL",
                    String.class)).containsExactly("CLEARED", "CLEARED");
        });
    }

    /** 没付清的桌，菜上完也不转；付清时都上完了的马上能转；作废的不等菜 */
    @Test
    void onlyAPaidCheckWaitsForItsDishes() {
        room(r -> {
            r.seat("T1", "C1");
            r.batch("B1", "C1");
            r.dish("B1", "L1", null, "READY");
            r.act("L1", "SERVE");
            assertThat(r.turnover("T1")).isEqualTo("IN_USE");
            r.status("C1", "CLOSED");
            assertThat(r.releasable("C1")).isTrue();

            r.batch("B2", "C2");
            r.dish("B2", "L2", null, "QUEUED");
            r.status("C2", "VOIDED");
            assertThat(r.releasable("C2")).isTrue();
        });
    }

    /** 付清后没叫起的轮次照样叫起、做、上；不能再开新轮次；桌子转待清后轮次不再认 */
    @Test
    void aHeldCourseIsStillFiredAndServedAfterPaying() {
        room(r -> {
            r.seat("T1", "C1");
            r.kitchen().course("COURSE", "C1", "HELD");
            r.batch("B1", "C1");
            r.dish("B1", "L1", "COURSE", "HELD");
            r.status("C1", "CLOSED");
            var service = r.kitchen().service();
            assertThat(service.courses("E", "S", "C1")).hasSize(1);
            assertThatThrownBy(() -> service.createCourse("E", "S", "A", "C1", new CourseReq("dessert", 2), "new"))
                    .isInstanceOf(BizException.class);
            assertThat(service.actCourse("E", "S", "A", "COURSE", new CourseActionReq(0L, "FIRE", null, null), "fire")
                    .status()).isEqualTo("FIRED");
            r.act("L1", "START");
            r.act("L1", "READY");
            assertThat(r.turnover("T1")).isEqualTo("IN_USE");
            r.act("L1", "SERVE");
            assertThat(r.turnover("T1")).isEqualTo("TO_CLEAN");
            assertThatThrownBy(() -> service.courses("E", "S", "C1")).isInstanceOf(BizException.class);
        });
    }

    /** 只剩一道，报损并重做一次做完：桌子留着等重做的，上完才转；只报损的照旧马上转 */
    @Test
    void theLastDishLostAndRemadeKeepsThePaidTable() {
        room(r -> {
            r.seat("T1", "C1");
            r.batch("B1", "C1");
            r.dish("B1", "L1", null, "SERVED");
            r.dish("B1", "L2", null, "READY");
            r.status("C1", "CLOSED");
            var service = r.kitchen().service();
            var remade = service.lossRemake("E", "S", "A", new LossRemakeReq("TL2", 0L, BigDecimal.ONE, "打翻了"), "K1")
                    .tasks().getFirst();
            assertThat(r.turnover("T1")).isEqualTo("IN_USE");
            assertThat(r.releasable("C1")).as("每分钟的扫描也不放").isFalse();
            long version = remade.version();
            for (String action : new String[] {"START", "READY", "SERVE"})
                service.act("E", "S", "A", remade.taskNo(),
                        new TaskActionReq(version++, action, BigDecimal.ONE, "test"), action);
            assertThat(r.turnover("T1")).isEqualTo("TO_CLEAN");

            r.seat("T2", "C2");
            r.batch("B2", "C2");
            r.dish("B2", "L3", null, "READY");
            r.status("C2", "CLOSED");
            r.act("L3", "LOSS");
            assertThat(r.turnover("T2")).isEqualTo("TO_CLEAN");
        });
    }

    /** 剩下的退掉也算完：厨房停做的当场转；没进厨房的要等，退光了就不等 */
    @Test
    void returnedDishesAreNotWaitedFor() {
        room(r -> {
            r.seat("T1", "C1");
            r.batch("B1", "C1");
            r.dish("B1", "L1", null, "SERVED");
            r.dish("B1", "L2", null, "QUEUED");
            r.status("C1", "CLOSED");
            r.act("L2", "VOID");
            assertThat(r.turnover("T1")).isEqualTo("TO_CLEAN");

            r.batch("B2", "C2");
            r.dish("B2", "L3", null, null);
            r.status("C2", "CLOSED");
            assertThat(r.releasable("C2")).as("受理了还没进厨房").isFalse();
            r.approvedReturn("R1", "B2", null);
            r.db().update("INSERT INTO fnb_return_item(tenant_no,entity_no,return_no,food_line_no,qty,kitchen_disposition,"
                    + "version,deleted) VALUES('MAIN','E','R1','L3',1,'CANCEL',0,0)");
            assertThat(r.releasable("C2")).isTrue();
        });
    }

    /** 各桌只等自己的菜：拆走的菜归别桌；一道分几份的，自己那份退了就不等，否则等整道做完，两桌一起转 */
    @Test
    void eachTableWaitsOnlyForItsOwnDishes() {
        room(r -> {
            r.seat("T1", "C1");
            r.seat("T2", "C2");
            r.batch("B1", "C1");
            r.dish("B1", "L1", null, "SERVED");
            r.dish("B1", "L2", null, "READY");
            r.db().update("INSERT INTO fnb_check_line_membership(entity_no,store_no,active_line_no,check_no,batch_no) "
                    + "VALUES('E','S','L2','C2','B1')");
            r.status("C1", "CLOSED");
            r.status("C2", "CLOSED");
            assertThat(r.releasable("C1")).as("L2 已经是 C2 的").isTrue();
            assertThat(r.releasable("C2")).isFalse();

            r.dish("B1", "L3", null, "READY");
            r.portion("P1", "B1", "L3", "C1", 1);
            r.portion("P2", "B1", "L3", "C2", 1);
            assertThat(r.releasable("C1")).isFalse();
            r.approvedReturn("R1", "B1", "{\"portions\":[{\"portionNo\":\"P1\",\"qty\":1}]}");
            assertThat(r.releasable("C1")).as("自己那份退了").isTrue();
            assertThat(r.releasable("C2")).isFalse();

            r.act("L2", "SERVE");
            assertThat(r.turnover("T2")).as("还有 L3 那份").isEqualTo("IN_USE");
            r.act("L3", "SERVE");
            assertThat(r.turnover("T2")).isEqualTo("TO_CLEAN");
        });
    }
}
