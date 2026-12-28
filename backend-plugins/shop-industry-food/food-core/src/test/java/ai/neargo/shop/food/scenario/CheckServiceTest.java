package ai.neargo.shop.food.scenario;

import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.test.util.AopTestUtils;
import ai.neargo.shop.food.service.support.LinePortions;
import ai.neargo.shop.food.service.impl.TableServiceImpl;
import ai.neargo.shop.food.dto.CheckLinesVO;

import static org.mockito.ArgumentMatchers.any;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.food.dto.ActionLogVO;
import ai.neargo.shop.food.dto.CheckResultVO;
import ai.neargo.shop.food.dto.CheckVO;
import ai.neargo.shop.food.dto.ClearCheckReq;
import ai.neargo.shop.food.dto.CombineTablesReq;
import ai.neargo.shop.food.dto.CreatePolicyReq;
import ai.neargo.shop.food.dto.CreateTableReq;
import ai.neargo.shop.food.dto.ListChecksQuery;
import ai.neargo.shop.food.dto.OpenCheckReq;
import ai.neargo.shop.food.dto.OpenSharedCheckReq;
import ai.neargo.shop.food.dto.OperationResultVO;
import ai.neargo.shop.food.dto.OperationVO;
import ai.neargo.shop.food.dto.SaveCheckSeatsReq;
import ai.neargo.shop.food.dto.SaveTableReq;
import ai.neargo.shop.food.dto.SeatReq;
import ai.neargo.shop.food.dto.TableCommands;
import ai.neargo.shop.food.dto.TableOccupancyVO;
import ai.neargo.shop.food.dto.TableVO;
import ai.neargo.shop.food.dto.TableVersionReq;
import ai.neargo.shop.food.dto.TransferCheckReq;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.GuestSessionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodBusinessOperationsMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SeatMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableAreaMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOccupancyMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOperationMapper;
import ai.neargo.shop.food.service.CheckService;
import ai.neargo.shop.food.port.PrepayTableCarts;
import ai.neargo.shop.food.service.StoreOperationService;
import ai.neargo.shop.food.service.TableService;
import ai.neargo.shop.food.service.impl.CheckServiceImpl;
import ai.neargo.shop.food.service.support.PrepayDiningBatches;
import ai.neargo.shop.food.service.support.PrepayTableOccupancy;
import ai.neargo.shop.food.service.support.TableOccupancyOperations;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.mapper.MapperFactoryBean;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ContextConsumer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

class CheckServiceTest extends FoodWriteGuardFixture {
    /** 交易步失败前插一个动作（模拟两步之间别处的改动）。 */
    static final java.util.concurrent.atomic.AtomicReference<Runnable> BEFORE_FAIL=new java.util.concurrent.atomic.AtomicReference<>();
    void run(ContextConsumer<AssertableApplicationContext> test) {
        runner().withUserConfiguration(StorePolicyPublicationTest.Publication.class,TableServiceTest.Areas.class,
                DiningSessionTest.Sessions.class,Checks.class).run(test);
    }
    /** 只给一条连接：握着一条又去要第二条的，等一秒就失败。 */
    void runOnOneConnection(ContextConsumer<AssertableApplicationContext> test) {
        runner().withPropertyValues("spring.datasource.hikari.maximum-pool-size=1",
                "spring.datasource.hikari.connection-timeout=1000")
                .withUserConfiguration(StorePolicyPublicationTest.Publication.class,TableServiceTest.Areas.class,
                        DiningSessionTest.Sessions.class,Checks.class).run(test);
    }
    Fixture fixture(AssertableApplicationContext c) { return fixture(c,"PREPAY"); }
    Fixture fixture(AssertableApplicationContext c,String payMode) {
        var f=new DiningSessionTest().fixture(c);
        String common="id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_no VARCHAR(32) DEFAULT 'MAIN',entity_no VARCHAR(32),"
                +"created_at DATETIME(3),created_by VARCHAR(32),updated_at DATETIME(3),updated_by VARCHAR(32),"
                +"version BIGINT DEFAULT 0,deleted INT DEFAULT 0,";
        for(String field:List.of("check_no VARCHAR(32)","seats INT","started_at DATETIME(3)",
                "sharing_mode VARCHAR(16) DEFAULT 'EXCLUSIVE'","resource_claim_no VARCHAR(32)",
                "source_kind VARCHAR(16)","source_no VARCHAR(32)","end_reason VARCHAR(24)"))
            f.sql().execute("ALTER TABLE fnb_table_occupancy ADD COLUMN "+field);
        f.sql().execute("CREATE TABLE fnb_check ("+common+"check_no VARCHAR(32) UNIQUE,store_no VARCHAR(32),business_date DATE,"
                +"policy_no VARCHAR(32),party_size INT,pay_mode VARCHAR(16),status VARCHAR(24),opened_at DATETIME(3),"
                +"closed_at DATETIME(3),service_employee_no VARCHAR(32),service_state VARCHAR(16),"
                +"current_settlement_no VARCHAR(64))");
        f.sql().execute("CREATE TABLE fnb_seat ("+common+"seat_no VARCHAR(32) UNIQUE,check_no VARCHAR(32),label VARCHAR(32),"
                +"guest_ref VARCHAR(32),UNIQUE(check_no,label))");
        String jsonType="true".equals(System.getenv("FOOD_TEST_DISPOSABLE")) ? "JSON":"VARCHAR(10000)";
        f.sql().execute("CREATE TABLE fnb_table_operation ("+common+"operation_no VARCHAR(32) UNIQUE,store_no VARCHAR(32),"
                +"kind VARCHAR(24),check_no VARCHAR(32),target_check_no VARCHAR(32),request_key VARCHAR(64),request_hash CHAR(64),"
                +"expected_versions "+jsonType+",target_scope "+jsonType+",resource_operation_ref VARCHAR(64),status VARCHAR(24),reason VARCHAR(255),"
                +"UNIQUE(store_no,kind,request_key))");
        PortionTable.create(f.sql());
        for(String name:List.of("fnb_order_batch","fnb_check_batch_membership","fnb_check_line_membership",
                "fnb_settlement_item","fnb_return"))
            f.sql().execute("CREATE TABLE "+name+" (entity_no VARCHAR(32),check_no VARCHAR(32),deleted INT DEFAULT 0)");
        // 堂食权益已并入人头权益（TDD §2.5）：按到店单挂在账单下，放题类才算。
        f.sql().execute("CREATE TABLE fnb_service_form (entity_no VARCHAR(32),check_no VARCHAR(32),form_no VARCHAR(32))");
        f.sql().execute("CREATE TABLE fnb_service_entitlement (entity_no VARCHAR(32),form_no VARCHAR(32),"
                +"entitlement_kind VARCHAR(16),status VARCHAR(10))");
        f.sql().execute("CREATE TABLE fnb_check_cart(entity_no VARCHAR(32),cart_no VARCHAR(32),check_no VARCHAR(32),status VARCHAR(16),"
                +"version BIGINT DEFAULT 0,updated_by VARCHAR(32))");
        f.sql().execute("CREATE TABLE fnb_check_cart_item(entity_no VARCHAR(32),cart_no VARCHAR(32),seat_no VARCHAR(32),deleted INT DEFAULT 0)");
        f.sql().execute("ALTER TABLE fnb_order_batch ADD COLUMN batch_no VARCHAR(32)");
        f.sql().execute("ALTER TABLE fnb_order_batch ADD COLUMN status VARCHAR(24)");
        for(String field:List.of("cart_no VARCHAR(32)","cart_version BIGINT","pay_mode VARCHAR(16)"))
            f.sql().execute("ALTER TABLE fnb_order_batch ADD COLUMN "+field);
        f.sql().execute("CREATE TABLE fnb_order_line (entity_no VARCHAR(32),batch_no VARCHAR(32),food_line_no VARCHAR(32),seat_no VARCHAR(32),deleted INT DEFAULT 0)");
        c.getBean(StoreOperationService.class).createPolicy("E","A","actor",new CreatePolicyReq("UTC",0,
                Instant.parse("2026-01-01T00:00:00Z"),payMode,List.of(),null,0L),"policy");
        return f;
    }
    TableVO table(AssertableApplicationContext c,String code) {
        return c.getBean(TableService.class).createTable("E","A","actor",new CreateTableReq("AREA1",code,code,4,0,null),code).table();
    }
    OpenCheckReq open(TableVO t,int party,String mode) {
        return new OpenCheckReq(List.of(t.tableNo()),party,"PREPAY",null,
                List.of(new TableVersionReq(t.tableNo(),t.version())),mode,List.of(),null);
    }
    @Test void opensAtomicallyAndReplaysOriginalCheck() {
        run(c -> {
            var f=fixture(c);var t=table(c,"T1");var s=c.getBean(CheckService.class);var req=open(t,3,"EXCLUSIVE");
            var first=s.openCheck("E","A","actor",req,"open");
            assertThat(first.check().status()).isEqualTo("OPEN");assertThat(first.check().partySize()).isEqualTo(3);
            assertThat(first.check().businessDate()).isEqualTo(LocalDate.now(ZoneOffset.UTC));
            assertThat(first.check().tableNos()).containsExactly(t.tableNo());
            assertThat(s.openCheck("E","A","actor",req,"open")).isEqualTo(first);
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_check",Integer.class)).isOne();
            assertThat(f.sql().queryForObject("SELECT sharing_mode FROM fnb_table_occupancy",String.class)).isEqualTo("EXCLUSIVE");
            assertThat(f.sql().queryForObject("SELECT turnover_state FROM fnb_table",String.class)).isEqualTo("IN_USE");
            assertThat(f.sql().queryForObject("SELECT version FROM fnb_table",Long.class)).isEqualTo(1);
            DiningSessionTest.code(() -> s.openCheck("E","A","actor",open(t,2,"EXCLUSIVE"),"other"),ErrorCode.CONFLICT);
        });
    }
    /** 开台补偿（ADR-068 修订二）：先占了桌、超时仍没有账单的占台被结束，桌台恢复；有账单的不动。 */
    @Test void openingRecoveryEndsOccupancyWithoutCheckAndKeepsRealOnes() {
        run(c -> {
            var f=fixture(c);var t1=table(c,"T1");var t2=table(c,"T2");var s=c.getBean(CheckService.class);
            var real=s.openCheck("E","A","actor",open(t1,2,"EXCLUSIVE"),"real").check();
            f.sql().update("INSERT INTO fnb_table_occupancy(tenant_no,entity_no,created_at,created_by,updated_at,updated_by,"
                    +"version,deleted,occupancy_no,table_no,check_no,seats,started_at) VALUES ('MAIN','E',?,'actor',?,'actor',0,0,"
                    +"'ORPHAN_OCC',?,'ORPHAN_CHECK',2,?)",
                    java.time.LocalDateTime.now(java.time.ZoneOffset.UTC).minusMinutes(10),
                    java.time.LocalDateTime.now(java.time.ZoneOffset.UTC).minusMinutes(10),t2.tableNo(),
                    java.time.LocalDateTime.now(java.time.ZoneOffset.UTC).minusMinutes(10));
            f.sql().update("UPDATE fnb_table_occupancy SET started_at=? WHERE check_no=?",
                    java.time.LocalDateTime.now(java.time.ZoneOffset.UTC).minusMinutes(10),real.checkNo());
            ai.neargo.shop.food.service.impl.CheckServiceImpl impl=
                    AopTestUtils.getUltimateTargetObject(s);
            assertThat(impl.recoverOpenings(java.time.Duration.ofMinutes(5),100)).isEqualTo(1);
            assertThat(f.sql().queryForObject("SELECT ended_at IS NOT NULL FROM fnb_table_occupancy WHERE occupancy_no='ORPHAN_OCC'",Boolean.class)).isTrue();
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_table_occupancy WHERE check_no=? AND ended_at IS NULL",Integer.class,real.checkNo())).isOne();
            assertThat(impl.recoverOpenings(java.time.Duration.ofMinutes(5),100)).isZero();
        });
    }
    /** 补做扫描按帐单号游标翻页：在用帐单占满一页时，排在后面的已结束帐单下一轮仍会被扫到。 */
    @Test void closingRecoveryPagesPastLiveChecks() {
        run(c -> {
            var f=fixture(c);var s=c.getBean(CheckService.class);
            s.openCheck("E","A","actor",open(table(c,"T1"),2,"EXCLUSIVE"),"live1");
            s.openCheck("E","A","actor",open(table(c,"T2"),2,"EXCLUSIVE"),"live2");
            var done=s.openCheck("E","A","actor",open(table(c,"T3"),2,"EXCLUSIVE"),"done").check();
            f.sql().update("UPDATE fnb_check SET check_no='ZZZZ_DONE',service_state='RELEASED' WHERE check_no=?",done.checkNo());
            f.sql().update("UPDATE fnb_table_occupancy SET check_no='ZZZZ_DONE' WHERE check_no=?",done.checkNo());
            ai.neargo.shop.food.service.impl.CheckServiceImpl impl=
                    AopTestUtils.getUltimateTargetObject(s);
            int ended=0;
            for(int round=0;round<3;round++) ended+=impl.recoverClosings(1);
            assertThat(ended).isOne();
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_table_occupancy WHERE check_no='ZZZZ_DONE' AND ended_at IS NULL",Integer.class)).isZero();
        });
    }
    /** 开台补偿不设「一天内」下限、同样翻页：任务停过一天留下的孤儿占台也会被结束。 */
    @Test void openingRecoveryReachesOldOrphansBehindLiveChecks() {
        run(c -> {
            var f=fixture(c);var s=c.getBean(CheckService.class);var t3=table(c,"T3");
            for(String key:List.of("live1","live2")) {
                var live=s.openCheck("E","A","actor",open(table(c,key.toUpperCase()),2,"EXCLUSIVE"),key).check();
                f.sql().update("UPDATE fnb_table_occupancy SET started_at=? WHERE check_no=?",
                        java.time.LocalDateTime.now(java.time.ZoneOffset.UTC).minusMinutes(10),live.checkNo());
            }
            var old=java.time.LocalDateTime.now(java.time.ZoneOffset.UTC).minusDays(2);
            f.sql().update("INSERT INTO fnb_table_occupancy(tenant_no,entity_no,created_at,created_by,updated_at,updated_by,"
                    +"version,deleted,occupancy_no,table_no,check_no,seats,started_at) VALUES ('MAIN','E',?,'actor',?,'actor',0,0,"
                    +"'OLD_OCC',?,'ZZZZ_ORPHAN',2,?)",old,old,t3.tableNo(),old);
            ai.neargo.shop.food.service.impl.CheckServiceImpl impl=
                    AopTestUtils.getUltimateTargetObject(s);
            int ended=0;
            for(int round=0;round<3;round++) ended+=impl.recoverOpenings(java.time.Duration.ofMinutes(5),1);
            assertThat(ended).isOne();
            assertThat(f.sql().queryForObject("SELECT ended_at IS NOT NULL FROM fnb_table_occupancy WHERE occupancy_no='OLD_OCC'",Boolean.class)).isTrue();
        });
    }
    /** 清台补做（ADR-068 修订二，订单域为准）：账单已结束而占台仍在的，扫描结束占台；在用账单不动。 */
    @Test void closingRecoveryEndsOccupancyOfFinishedChecks() {
        run(c -> {
            var f=fixture(c);var t1=table(c,"T1");var t2=table(c,"T2");var s=c.getBean(CheckService.class);
            var done=s.openCheck("E","A","actor",open(t1,2,"EXCLUSIVE"),"done").check();
            var live=s.openCheck("E","A","actor",open(t2,2,"EXCLUSIVE"),"live").check();
            f.sql().update("UPDATE fnb_check SET service_state='RELEASED' WHERE check_no=?",done.checkNo());
            ai.neargo.shop.food.service.impl.CheckServiceImpl impl=
                    AopTestUtils.getUltimateTargetObject(s);
            assertThat(impl.recoverClosings(100)).isEqualTo(1);
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_table_occupancy WHERE check_no=? AND ended_at IS NULL",Integer.class,done.checkNo())).isZero();
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_table_occupancy WHERE check_no=? AND ended_at IS NULL",Integer.class,live.checkNo())).isOne();
            assertThat(f.sql().queryForObject("SELECT turnover_state FROM fnb_table WHERE table_no=?",String.class,t1.tableNo())).isEqualTo("TO_CLEAN");
            assertThat(impl.recoverClosings(100)).isZero();
        });
    }
    static TableOccupancyOperations tableOps(AssertableApplicationContext c,TableOccupancyOperations.Vacated vacated) {
        return new TableOccupancyOperations(c.getBean(TableAreaMapper.class),c.getBean(TableMapper.class),
                c.getBean(TableOccupancyMapper.class),c.getBean(TableOperationMapper.class),null,null,
                c.getBean("transactionManager",PlatformTransactionManager.class),new ObjectMapper(),vacated);
    }
    /** 放台：结束占台、桌台不再是用餐中、通知这桌已空；重做不再改。 */
    @Test void serviceReleaseFreesTheTableAndTellsTheSessionOwner() {
        run(c -> {
            var f=fixture(c);var t=table(c,"T1");var s=c.getBean(CheckService.class);
            var check=s.openCheck("E","A","actor",open(t,2,"EXCLUSIVE"),"open").check();
            var vacated=new ArrayList<String>();
            var ops=tableOps(c,(entity,store,table,actor) -> vacated.add(table));
            ops.release("E","A",check.checkNo(),"actor");
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_table_occupancy WHERE ended_at IS NULL",Integer.class)).isZero();
            assertThat(f.sql().queryForObject("SELECT turnover_state FROM fnb_table",String.class)).isEqualTo("TO_CLEAN");
            DiningSessionTest.code(() -> s.openCheck("E","A","actor",open(c.getBean(TableService.class)
                    .getTable("E","A",t.tableNo()).table(),2,"EXCLUSIVE"),"again"),ErrorCode.CONFLICT);
            assertThat(vacated).containsExactly(t.tableNo());
            long version=f.sql().queryForObject("SELECT version FROM fnb_table",Long.class);
            ops.release("E","A",check.checkNo(),"actor");
            assertThat(f.sql().queryForObject("SELECT version FROM fnb_table",Long.class)).isEqualTo(version);
        });
    }
    /** 帐单并到别桌：占用记成换走，不是客人先走。 */
    @Test void aMergedTableIsRecordedAsMoved() {
        run(c -> {
            var f=fixture(c);var t=table(c,"T1");
            var check=c.getBean(CheckService.class).openCheck("E","A","actor",open(t,2,"EXCLUSIVE"),"open").check();
            tableOps(c,(entity,store,table,actor) -> { }).mergedAway("E","A",check.checkNo(),"actor");
            assertThat(f.sql().queryForObject("SELECT end_reason FROM fnb_table_occupancy",String.class)).isEqualTo("MOVED");
            assertThat(state(f,t)).isEqualTo("TO_CLEAN");
        });
    }
    /** 并桌做到一半断了，由后台收尾：帐单是并走的记成换走，其他的照旧是清台。 */
    @Test void aMergeFinishedInTheBackgroundIsRecordedAsMovedToo() {
        for(var example:java.util.Map.of("MERGED","MOVED","VOIDED","CLEARED").entrySet()) run(c -> {
            var f=fixture(c);var t=table(c,"T1");
            CheckServiceImpl impl=AopTestUtils.getUltimateTargetObject(c.getBean(CheckService.class));
            impl.openCheck("E","A","actor",open(t,2,"EXCLUSIVE"),"open");
            f.sql().update("UPDATE fnb_check SET status=?,service_state='RELEASED'",example.getKey());
            assertThat(impl.recoverClosings(100)).isOne();
            assertThat(f.sql().queryForObject("SELECT end_reason FROM fnb_table_occupancy",String.class))
                    .isEqualTo(example.getValue());
            assertThat(state(f,t)).isEqualTo("TO_CLEAN");
        });
    }
    /** 预约、候位入座的先付桌：没付款时帐单照旧占着；付了款，空帐单作废，同一段占用转给先付单，坐下的时间不变。 */
    @Test void aPaidOrderTakesOverTheSeatOfAnEmptyPrepayCheck() {
        for(boolean interrupted:List.of(false,true)) run(c -> {
            var f=fixture(c,"PREPAY");var t=table(c,"T1");
            var template=c.getBean("foodSqlSessionTemplate",SqlSessionTemplate.class);
            if(!template.getConfiguration().hasMapper(OrderBatchMapper.class))
                template.getConfiguration().addMapper(OrderBatchMapper.class);
            f.sql().execute("DROP TABLE fnb_order_batch");CartServiceTest.create(f.sql(),FnbOrderBatch.class);
            var s=c.getBean(CheckService.class);
            CheckServiceImpl impl=AopTestUtils.getUltimateTargetObject(s);
            var check=s.openCheck("E","A","actor",open(t,2,"EXCLUSIVE"),"open").check();
            var sat=f.sql().queryForObject("SELECT started_at FROM fnb_table_occupancy",java.time.LocalDateTime.class);
            var occupancy=new PrepayTableOccupancy(new PrepayDiningBatches(template.getMapper(OrderBatchMapper.class),
                    null,java.time.Clock.systemUTC()),tableOps(c,(entity,store,table,actor) -> { }),() -> null)
                    .withChecks(() -> impl);
            String frozen="{\"tableNo\":\""+t.tableNo()+"\"}";
            f.sql().update("INSERT INTO fnb_order_batch(entity_no,store_no,batch_no,status,pay_mode,fulfillment,frozen_request,"
                    +"created_at,version,deleted) VALUES('E','A','B1','BOUND','PREPAY','DINE_IN',?,?,0,0)",frozen,sat.plusSeconds(1));
            occupancy.afterBatchChanged("E","A",frozen);
            assertThat(s.getCheck("E","A",check.checkNo()).check().status()).as("还没付款").isEqualTo("OPEN");

            f.sql().update("UPDATE fnb_order_batch SET status='ACCEPTED',accepted_at=?",sat.plusSeconds(2));
            if(interrupted) {
                assertThat(impl.closeEmpty("E","A",check.checkNo())).isTrue();
                assertThat(impl.recoverClosings(100)).as("正在转给先付单，不能当成客人走了").isZero();
                assertThat(occupancy.recover(10)).isOne();
            } else occupancy.afterBatchChanged("E","A",frozen);
            assertThat(occupancy.recover(10)).isZero();
            assertThat(s.getCheck("E","A",check.checkNo()).check().status()).isEqualTo("VOIDED");
            var row=f.sql().queryForMap("SELECT * FROM fnb_table_occupancy");
            assertThat(row).containsEntry("SOURCE_KIND","PREPAY").containsEntry("SOURCE_NO","B1").containsEntry("CHECK_NO",null)
                    .containsEntry("ENDED_AT",null);
            assertThat(f.sql().queryForObject("SELECT started_at FROM fnb_table_occupancy",java.time.LocalDateTime.class)).isEqualTo(sat);
            assertThat(state(f,t)).isEqualTo("IN_USE");
            assertThat(impl.recoverClosings(100)).isZero();
        });
    }
    /** 后付帐单、点过菜的帐单都不动。 */
    @Test void onlyEmptyPrepayChecksAreClosed() {
        run(c -> {
            var f=fixture(c);CheckServiceImpl impl=AopTestUtils.getUltimateTargetObject(c.getBean(CheckService.class));
            var check=impl.openCheck("E","A","actor",open(table(c,"T1"),2,"EXCLUSIVE"),"open").check().checkNo();
            f.sql().update("UPDATE fnb_check SET pay_mode='POSTPAY'");
            assertThat(impl.closeEmpty("E","A",check)).isFalse();
            f.sql().update("UPDATE fnb_check SET pay_mode='PREPAY'");
            f.sql().update("INSERT INTO fnb_order_batch(entity_no,check_no) VALUES('E',?)",check);
            assertThat(impl.closeEmpty("E","A",check)).isFalse();
            f.sql().update("DELETE FROM fnb_order_batch");
            assertThat(impl.closeEmpty("E","A",check)).isTrue();
        });
    }
    /** 先付桌：第一次下单写一行占用，再下单顺延，到时转待清并关旧车；没付成的直接空闲、不撤会话。 */
    @Test void prepayBatchesKeepOneOccupancyUntilTheDiningTimeRunsOut() {
        run(c -> {
            var f=fixture(c);var t=table(c,"T1");var t2=table(c,"T2");
            var template=c.getBean("foodSqlSessionTemplate",SqlSessionTemplate.class);
            if(!template.getConfiguration().hasMapper(OrderBatchMapper.class))
                template.getConfiguration().addMapper(OrderBatchMapper.class);
            f.sql().execute("DROP TABLE fnb_order_batch");CartServiceTest.create(f.sql(),FnbOrderBatch.class);
            var vacated=new ArrayList<String>();var closed=new ArrayList<String>();
            PrepayTableCarts carts=(entity,store,table,operator) -> { closed.add(table);return 1; };
            var occupancy=new PrepayTableOccupancy(new PrepayDiningBatches(template.getMapper(OrderBatchMapper.class),
                    null,java.time.Clock.systemUTC()),tableOps(c,(entity,store,table,actor) -> vacated.add(table)),() -> carts);
            String frozen="{\"tableNo\":\""+t.tableNo()+"\"}";
            String insert="INSERT INTO fnb_order_batch(entity_no,store_no,batch_no,status,pay_mode,fulfillment,frozen_request,"
                    +"accepted_at,version,deleted) VALUES('E','A',?,?,'PREPAY','DINE_IN',?,?,0,0)";
            f.sql().update(insert,"B1","BOUND",frozen,null);
            occupancy.afterBatchChanged("E","A",frozen);occupancy.afterBatchChanged("E","A",frozen);
            var row=f.sql().queryForMap("SELECT * FROM fnb_table_occupancy");
            assertThat(row.get("SOURCE_KIND")).isEqualTo("PREPAY");assertThat(row.get("SOURCE_NO")).isEqualTo("B1");
            assertThat(row.get("CHECK_NO")).isNull();assertThat(row.get("SEATS")).isEqualTo(4);
            assertThat(state(f,t)).isEqualTo("IN_USE");
            DiningSessionTest.code(() -> c.getBean(CheckService.class).openCheck("E","A","actor",open(c.getBean(TableService.class)
                    .getTable("E","A",t.tableNo()).table(),2,"EXCLUSIVE"),"taken"),ErrorCode.CONFLICT);
            // 没付就撤：直接空闲，客人还坐着，不撤会话也不关车
            f.sql().update("UPDATE fnb_order_batch SET status='CANCELLED'");
            occupancy.afterBatchChanged("E","A",frozen);
            assertThat(f.sql().queryForObject("SELECT end_reason FROM fnb_table_occupancy",String.class)).isEqualTo("COMPENSATED");
            assertThat(state(f,t)).isEqualTo("IDLE");assertThat(vacated).isEmpty();
            // 付清、再下一单：还是一行；第一单到时、第二单没到时不结束
            var now=java.time.LocalDateTime.now(ZoneOffset.UTC);
            f.sql().update(insert,"B2","BOUND",frozen,null);occupancy.afterBatchChanged("E","A",frozen);
            f.sql().update("UPDATE fnb_table_occupancy SET started_at=? WHERE source_no='B2'",now.minusHours(3));
            f.sql().update("UPDATE fnb_order_batch SET status='ACCEPTED',accepted_at=? WHERE batch_no='B2'",now.minusHours(2));
            f.sql().update(insert,"B3","ACCEPTED",frozen,now.minusMinutes(80));
            assertThat(occupancy.recover(10)).isZero();
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_table_occupancy WHERE ended_at IS NULL",Integer.class)).isOne();
            f.sql().update("UPDATE fnb_order_batch SET accepted_at=? WHERE batch_no='B3'",now.minusMinutes(91));
            assertThat(occupancy.recover(10)).isOne();
            assertThat(f.sql().queryForObject("SELECT end_reason FROM fnb_table_occupancy WHERE source_no='B2'",String.class))
                    .isEqualTo("EXPIRED");
            assertThat(state(f,t)).isEqualTo("TO_CLEAN");
            assertThat(vacated).containsExactly(t.tableNo());assertThat(closed).containsExactly(t.tableNo());
            // 上线前就有的单没有占用行，扫描补上
            f.sql().update(insert,"OLD","ACCEPTED","{\"tableNo\":\""+t2.tableNo()+"\"}",now.minusMinutes(30));
            assertThat(occupancy.recover(10)).isOne();assertThat(occupancy.recover(10)).isZero();
            assertThat(state(f,t2)).isEqualTo("IN_USE");
            var history=c.getBean(TableService.class).listOccupancies("E","A",
                    new TableCommands.OccupancyList(t.tableNo(),null,null,1,20)).records();
            assertThat(history).extracting(TableOccupancyVO::endReason).containsExactly("COMPENSATED","EXPIRED");
            assertThat(history.getLast().seats()).isEqualTo(4);
            assertThat(history.getLast().partySize()).as("先付没问人数").isNull();
            assertThat(c.getBean(TableService.class).listOccupancies("E","A",new TableCommands.OccupancyList(null,
                    now.minusMinutes(31).toInstant(ZoneOffset.UTC),now.minusMinutes(20).toInstant(ZoneOffset.UTC),null,null))
                    .records()).extracting(TableOccupancyVO::sourceNo).containsExactlyInAnyOrder("OLD","B2");
            DiningSessionTest.code(() -> c.getBean(TableService.class).listOccupancies("E","B",
                    new TableCommands.OccupancyList(t.tableNo(),null,null,1,20)),ErrorCode.NOT_FOUND);
        });
    }
    /** 先付客人提早离开：店员清台后直接空闲，上一桌的批次（含之后才付清的）不把桌重新占上，新单照常占。 */
    @Test void cleaningAnEarlyLeftPrepayTableStaysIdleUntilTheNextOrder() {
        runOnOneConnection(c -> {
            var f=fixture(c);var t=table(c,"T1");var held=table(c,"T2");
            var template=c.getBean("foodSqlSessionTemplate",SqlSessionTemplate.class);
            if(!template.getConfiguration().hasMapper(OrderBatchMapper.class))
                template.getConfiguration().addMapper(OrderBatchMapper.class);
            f.sql().execute("DROP TABLE fnb_order_batch");CartServiceTest.create(f.sql(),FnbOrderBatch.class);
            var vacated=new ArrayList<String>();var closed=new ArrayList<String>();
            PrepayTableCarts carts=(entity,store,table,operator) -> { closed.add(table);return 1; };
            var ops=tableOps(c,(entity,store,table,actor) -> {
                f.sql().queryForObject("SELECT 1",Integer.class);vacated.add(table);
            });
            var dining=new PrepayDiningBatches(template.getMapper(OrderBatchMapper.class),null,
                    java.time.Clock.systemUTC()).withOccupancies(() -> ops);
            var occupancy=new PrepayTableOccupancy(dining,ops,() -> carts);
            var service=c.getBean(TableService.class);
            TableServiceImpl impl=
                    AopTestUtils.getUltimateTargetObject(service);
            var beans=new DefaultListableBeanFactory();
            beans.registerSingleton("ops",ops);beans.registerSingleton("carts",carts);
            impl.setOccupancyOperations(beans.getBeanProvider(TableOccupancyOperations.class));
            impl.setPrepayCarts(beans.getBeanProvider(PrepayTableCarts.class));
            String frozen="{\"tableNo\":\""+t.tableNo()+"\"}";
            String insert="INSERT INTO fnb_order_batch(entity_no,store_no,batch_no,status,pay_mode,fulfillment,frozen_request,"
                    +"accepted_at,created_at,version,deleted) VALUES('E','A',?,?,'PREPAY','DINE_IN',?,?,?,0,0)";
            var utc=java.time.LocalDateTime.now(ZoneOffset.UTC);
            f.sql().update(insert,"PAID","ACCEPTED",frozen,utc.minusMinutes(9),utc.minusMinutes(10));
            f.sql().update(insert,"UNPAID","BOUND",frozen,null,utc.minusMinutes(5));
            occupancy.afterBatchChanged("E","A",frozen);
            assertThat(state(f,t)).isEqualTo("IN_USE");assertThat(dining.dining("E","A",t.tableNo())).hasSize(2);

            var cleaned=service.cleanTable("E","A",t.tableNo(),"actor",
                    service.getTable("E","A",t.tableNo()).table().version(),"early").table();
            assertThat(cleaned.turnoverState()).isEqualTo("IDLE");
            assertThat(vacated).containsExactly(t.tableNo());assertThat(closed).containsExactly(t.tableNo());
            assertThat(f.sql().queryForObject("SELECT end_reason FROM fnb_table_occupancy",String.class)).isEqualTo("CLEARED");
            assertThat(dining.dining("E","A",t.tableNo())).isEmpty();
            assertThat(occupancy.recover(10)).isZero();
            f.sql().update("UPDATE fnb_order_batch SET status='ACCEPTED',accepted_at=? WHERE batch_no='UNPAID'",
                    java.time.LocalDateTime.now(ZoneOffset.UTC).plusSeconds(1));
            occupancy.afterBatchChanged("E","A",frozen);
            assertThat(occupancy.recover(10)).isZero();assertThat(state(f,t)).isEqualTo("IDLE");

            f.sql().update(insert,"NEXT","BOUND",frozen,null,java.time.LocalDateTime.now(ZoneOffset.UTC).plusSeconds(1));
            occupancy.afterBatchChanged("E","A",frozen);
            assertThat(state(f,t)).isEqualTo("IN_USE");
            assertThat(service.cleanTable("E","A",t.tableNo(),"actor",cleaned.version()-1,"early").table())
                    .as("重放回原结果，不清下一桌").isEqualTo(cleaned);
            assertThat(state(f,t)).isEqualTo("IN_USE");assertThat(closed).hasSize(1);
            assertThat(dining.dining("E","A",t.tableNo())).extracting(FnbOrderBatch::getBatchNo).containsExactly("NEXT");

            // 预点单占着的桌仍走结帐、放台
            c.getBean(CheckService.class).openCheck("E","A","actor",open(held,2,"EXCLUSIVE"),"held");
            DiningSessionTest.code(() -> service.cleanTable("E","A",held.tableNo(),"actor",
                    service.getTable("E","A",held.tableNo()).table().version(),"held-clean"),ErrorCode.CONFLICT);
            assertThat(state(f,held)).isEqualTo("IN_USE");
        });
    }
    /** 付清后店员随时能清台，不必等菜上完：只清这一张，补做扫描不会把清好的桌又标成待清；拼桌里还有没付清的不能清。 */
    @Test void staffMayCleanAPaidTableWithoutWaitingForItsDishes() {
        run(c -> {
            var f=fixture(c);var t1=table(c,"T1");var t2=table(c,"T2");var service=c.getBean(TableService.class);
            var checks=c.getBean(CheckService.class);
            var check=checks.openCheck("E","A","actor",new OpenCheckReq(List.of(t1.tableNo(),t2.tableNo()),6,"PREPAY",null,
                    List.of(new TableVersionReq(t1.tableNo(),t1.version()),new TableVersionReq(t2.tableNo(),t2.version())),
                    "EXCLUSIVE",List.of(),null),"open").check();
            var vacated=new ArrayList<String>();
            var ops=tableOps(c,(entity,store,table,actor) -> vacated.add(table));
            var beans=new DefaultListableBeanFactory();beans.registerSingleton("ops",ops);
            beans.registerSingleton("checks",c.getBean(CheckMapper.class));
            TableServiceImpl impl=AopTestUtils.getUltimateTargetObject(service);
            impl.setOccupancyOperations(beans.getBeanProvider(TableOccupancyOperations.class));
            impl.setChecks(beans.getBeanProvider(CheckMapper.class));
            DiningSessionTest.code(() -> service.cleanTable("E","A",t1.tableNo(),"actor",
                    service.getTable("E","A",t1.tableNo()).table().version(),"unpaid"),ErrorCode.CONFLICT);

            f.sql().update("UPDATE fnb_check SET status='CLOSED' WHERE check_no=?",check.checkNo());
            assertThat(service.cleanTable("E","A",t1.tableNo(),"actor",
                    service.getTable("E","A",t1.tableNo()).table().version(),"paid").table().turnoverState()).isEqualTo("IDLE");
            assertThat(vacated).containsExactly(t1.tableNo());assertThat(state(f,t2)).isEqualTo("IN_USE");
            ops.endClosed("E","A",check.checkNo());
            assertThat(state(f,t1)).isEqualTo("IDLE");assertThat(state(f,t2)).isEqualTo("TO_CLEAN");
            assertThat(f.sql().queryForList("SELECT DISTINCT end_reason FROM fnb_table_occupancy",String.class))
                    .containsExactly("CLEARED");
        });
    }
    private static String state(Fixture f,TableVO t) {
        return f.sql().queryForObject("SELECT turnover_state FROM fnb_table WHERE table_no=?",String.class,t.tableNo());
    }
    @Test void permitsNoTableAndRejectsUnverifiedCapabilitiesAndForeignResources() {
        run(c -> {
            fixture(c);var t=table(c,"T1");var s=c.getBean(CheckService.class);
            var noTable=new OpenCheckReq(List.of(),1,"PREPAY",null,List.of(),"EXCLUSIVE",List.of(),null);
            assertThat(s.openCheck("E","A","actor",noTable,"fast").check().tableNos()).isEmpty();
            DiningSessionTest.code(() -> s.openCheck("E","B","actor",open(t,2,"SHARED"),"foreign"),ErrorCode.NOT_FOUND);
            DiningSessionTest.code(() -> s.openCheck("E","A","actor",open(t,5,"SHARED"),"too-many"),ErrorCode.CONFLICT);
            DiningSessionTest.code(() -> s.openCheck("E","A","actor",new OpenCheckReq(List.of(),1,"POSTPAY",null,List.of(),"EXCLUSIVE",List.of(),null),"postpay"),ErrorCode.CONFLICT);
            DiningSessionTest.code(() -> s.openCheck("E","A","actor",new OpenCheckReq(List.of(),1,"PREPAY","reservation",List.of(),"EXCLUSIVE",List.of(),null),"res"),ErrorCode.FORBIDDEN);
        });
    }
    @Test void sharedChecksRespectCapacityAndKeepGroupsIndependent() {
        run(c -> {
            var f=fixture(c);var t=table(c,"T1");var s=c.getBean(CheckService.class);
            var first=s.openCheck("E","A","actor",open(t,2,"SHARED"),"one");
            var second=s.openSharedCheck("E","A",t.tableNo(),"actor",new OpenSharedCheckReq(1L,2,"PREPAY"),"two");
            assertThat(second.check().checkNo()).isNotEqualTo(first.check().checkNo());
            assertThat(f.sql().queryForObject("SELECT SUM(seats) FROM fnb_table_occupancy WHERE ended_at IS NULL",Integer.class)).isEqualTo(4);
            DiningSessionTest.code(() -> s.openSharedCheck("E","A",t.tableNo(),"actor",new OpenSharedCheckReq(2L,1,"PREPAY"),"full"),ErrorCode.CONFLICT);
            assertThat(s.getCheck("E","A",first.check().checkNo()).occupancies()).hasSize(1);
            assertThat(s.getCheck("E","A",first.check().checkNo()).occupancies().getFirst().checkNo()).isEqualTo(first.check().checkNo());
        });
    }
    @Test void expandingExclusiveTableNeverAllowsSharing() {
        run(c -> {
            fixture(c);var t=table(c,"T1");var s=c.getBean(CheckService.class);
            s.openCheck("E","A","actor",open(t,2,"EXCLUSIVE"),"open");
            c.getBean(TableService.class).saveTable("E","A",t.tableNo(),"actor",new SaveTableReq("AREA1","加位",8,0,1L),"expand");
            DiningSessionTest.code(() -> s.openSharedCheck("E","A",t.tableNo(),"actor",new OpenSharedCheckReq(2L,1,"PREPAY"),"share"),ErrorCode.CONFLICT);
        });
    }
    @Test void listAndDetailAreScopedAndSeatsKeepStableIdentity() {
        run(c -> {
            var f=fixture(c);var t=table(c,"T1");var s=c.getBean(CheckService.class);
            var req=new OpenCheckReq(List.of(t.tableNo()),2,"PREPAY",null,List.of(new TableVersionReq(t.tableNo(),0L)),
                    "SHARED",List.of(new SeatReq(null,"1",null),new SeatReq(null,"2",null)),null);
            var check=s.openCheck("E","A","actor",req,"open").check();
            var before=s.getCheck("E","A",check.checkNo());assertThat(before.seats()).hasSize(2);
            var seat=before.seats().stream().filter(x -> x.label().equals("1")).findFirst().orElseThrow();
            assertThat(s.listChecks("E","A",null).records()).containsExactly(check);
            assertThat(s.listChecks("E","B",null).total()).isZero();
            // 放了台还没结的帐单：状态仍开着、服务状态已放台
            assertThat(check.serviceState()).isEqualTo("OPEN");
            var released=new ListChecksQuery(null,null,"LIVE",null,"RELEASED");
            assertThat(s.listChecks("E","A",released).total()).isZero();
            f.sql().update("UPDATE fnb_check SET service_state='RELEASED' WHERE check_no=?",check.checkNo());
            assertThat(s.listChecks("E","A",released).records()).singleElement().satisfies(row -> {
                assertThat(row.status()).isEqualTo("OPEN");assertThat(row.serviceState()).isEqualTo("RELEASED");
            });
            assertThat(s.listChecks("E","A",new ListChecksQuery(null,null,"LIVE",null,"OPEN")).total()).isZero();
            DiningSessionTest.code(() -> s.listChecks("E","A",new ListChecksQuery(null,null,null,null,"X")),ErrorCode.BAD_REQUEST);
            f.sql().update("UPDATE fnb_check SET service_state='OPEN' WHERE check_no=?",check.checkNo());
            DiningSessionTest.code(() -> s.getCheck("E","B",check.checkNo()),ErrorCode.NOT_FOUND);
            var changed=s.saveSeats("E","A",check.checkNo(),"actor",new SaveCheckSeatsReq(0L,1,List.of(seat),"离席"),"seats");
            assertThat(changed.check().version()).isEqualTo(1);
            assertThat(s.getCheck("E","A",check.checkNo()).seats()).containsExactly(seat);
            s.saveSeats("E","A",check.checkNo(),"actor",new SaveCheckSeatsReq(1L,2,before.seats(),"恢复"),"restore");
            assertThat(s.getCheck("E","A",check.checkNo()).seats()).containsExactlyElementsOf(before.seats());
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_seat",Integer.class)).isEqualTo(2);
            // 下单后也能改人数；有菜占着的座位不能删、不能改名，菜退回来的（批次取消）就能删
            var other=before.seats().stream().filter(x -> !x.equals(seat)).findFirst().orElseThrow();
            f.sql().update("INSERT INTO fnb_order_batch(entity_no,check_no,batch_no,status) VALUES('E',?,'B1','ACCEPTED')",check.checkNo());
            f.sql().update("INSERT INTO fnb_order_line(entity_no,batch_no,food_line_no,seat_no) VALUES('E','B1','L1',?)",other.seatNo());
            DiningSessionTest.code(() -> s.saveSeats("E","A",check.checkNo(),"actor",new SaveCheckSeatsReq(2L,1,List.of(seat),"走一位"),"used"),ErrorCode.CONFLICT);
            DiningSessionTest.code(() -> s.saveSeats("E","A",check.checkNo(),"actor",new SaveCheckSeatsReq(2L,2,
                    List.of(seat,new SeatReq(other.seatNo(),"改名",null)),"改名"),"rename-used"),ErrorCode.CONFLICT);
            assertThat(f.sql().queryForObject("SELECT seats FROM fnb_table_occupancy",Integer.class)).isEqualTo(2);
            assertThat(s.saveSeats("E","A",check.checkNo(),"actor",new SaveCheckSeatsReq(2L,3,before.seats(),"加一位"),"more")
                    .check().partySize()).isEqualTo(3);
            f.sql().update("UPDATE fnb_order_batch SET status='CANCELLED'");
            assertThat(s.saveSeats("E","A",check.checkNo(),"actor",new SaveCheckSeatsReq(3L,1,List.of(seat),"走两位"),"less")
                    .check().partySize()).isOne();
        });
    }
    @Test void clearIsExplicitPreservesOtherGroupsAndRecordsRecoverableHistory() {
        run(c -> {
            var f=fixture(c);var t=table(c,"T1");var s=c.getBean(CheckService.class);
            var one=s.openCheck("E","A","actor",open(t,2,"SHARED"),"one").check();
            var two=s.openSharedCheck("E","A",t.tableNo(),"actor",new OpenSharedCheckReq(1L,2,"PREPAY"),"two").check();
            var occ=s.getCheck("E","A",one.checkNo()).occupancies().getFirst();
            var req=new ClearCheckReq(0L,"客人离店",null,List.of(occ.occupancyNo()));
            var result=s.clearCheck("E","A",one.checkNo(),"actor",req,"clear");
            assertThat(s.clearCheck("E","A",one.checkNo(),"actor",req,"clear")).isEqualTo(result);
            assertThat(s.getTableOperation("E","A",result.operationNo()).operation()).isEqualTo(result);
            assertThat(s.getCheck("E","A",one.checkNo()).check().status()).isEqualTo("VOIDED");
            assertThat(s.getCheck("E","A",two.checkNo()).occupancies()).hasSize(1);
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_table_occupancy",Integer.class)).isEqualTo(2);
            assertThat(f.sql().queryForObject("SELECT turnover_state FROM fnb_table",String.class)).isEqualTo("IN_USE");
            assertThat(s.listActions("E","A",one.checkNo(),null).records()).extracting(ActionLogVO::action).contains("OPEN_CHECK","CLEAR");
            DiningSessionTest.code(() -> s.getTableOperation("E","B",result.operationNo()),ErrorCode.NOT_FOUND);
            var otherOcc=s.getCheck("E","A",two.checkNo()).occupancies().getFirst();
            s.clearCheck("E","A",two.checkNo(),"actor",new ClearCheckReq(0L,"已清洁",null,List.of(otherOcc.occupancyNo())),"two-clear");
            assertThat(f.sql().queryForObject("SELECT turnover_state FROM fnb_table",String.class)).isEqualTo("TO_CLEAN");
        });
    }
    @Test void tradeFactsAndDraftsBlockClearWithoutMutatingHistory() {
        for(String payMode:List.of("PREPAY","POSTPAY"))
        for(String fact:List.of("fnb_order_batch","fnb_check_batch_membership","fnb_order_line_portion","fnb_settlement_item","fnb_return","buffet_entitlement","fnb_check_cart")) {
            run(c -> {
                var f=fixture(c,payMode);var t=table(c,"T1");var target=table(c,"T2");var s=c.getBean(CheckService.class);
                var check=s.openCheck("E","A","actor",new OpenCheckReq(List.of(t.tableNo()),2,payMode,null,List.of(new TableVersionReq(t.tableNo(),t.version())),"EXCLUSIVE",List.of(),null),"open").check();
                var occ=s.getCheck("E","A",check.checkNo()).occupancies().getFirst();
                if(fact.equals("buffet_entitlement")) {
                    f.sql().update("INSERT INTO fnb_service_form(entity_no,check_no,form_no) VALUES('E',?,'FORM1')",check.checkNo());
                    f.sql().update("INSERT INTO fnb_service_entitlement(entity_no,form_no,entitlement_kind,status) VALUES('E','FORM1','BUFFET','ACTIVE')");
                } else
                { if(fact.equals("fnb_check_cart")) f.sql().update("INSERT INTO fnb_check_cart_item(entity_no,cart_no) VALUES('E','CART1')");
                f.sql().update("INSERT INTO "+fact+"(entity_no,check_no"+(fact.equals("fnb_check_cart")?",cart_no,status":"")+") VALUES('E',?"+(fact.equals("fnb_check_cart")?",'CART1','OPEN'":"")+")",check.checkNo()); }
                DiningSessionTest.code(() -> s.clearCheck("E","A",check.checkNo(),"actor",
                        new ClearCheckReq(0L,"离店",null,List.of(occ.occupancyNo())),"clear"),ErrorCode.CONFLICT);
                assertThat(s.getCheck("E","A",check.checkNo()).occupancies()).containsExactly(occ);
                assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_table_operation",Integer.class)).isZero();
                // 改人数不看有没有单，只有放题还挡
                if(fact.equals("buffet_entitlement")) DiningSessionTest.code(() -> s.saveSeats("E","A",check.checkNo(),"actor",
                        new SaveCheckSeatsReq(0L,3,List.of(),"变更人数"),"seats"),ErrorCode.CONFLICT);
                else assertThat(s.saveSeats("E","A",check.checkNo(),"actor",new SaveCheckSeatsReq(0L,3,List.of(),"变更人数"),"seats")
                        .check().partySize()).isEqualTo(3);
            });
        }
    }
    /** 换桌、加桌之后，客人坐下的时间照旧，不从换桌那刻重算 */
    @Test void movingKeepsTheTimeTheGuestsSatDown() {
        run(c -> {
            var f=fixture(c);var first=table(c,"T1");var target=table(c,"T2");var s=c.getBean(CheckService.class);
            var check=s.openCheck("E","A","actor",open(first,2,"EXCLUSIVE"),"open").check();
            var sat=Instant.parse("2026-12-24T03:00:00Z");
            var at=java.time.LocalDateTime.ofInstant(sat,ZoneOffset.UTC);
            f.sql().update("UPDATE fnb_check SET opened_at=?",at);
            f.sql().update("UPDATE fnb_table_occupancy SET started_at=?",at);
            s.transferCheck("E","A",check.checkNo(),"actor",new TransferCheckReq(0L,"换到窗边",null,List.of(target.tableNo()),
                    List.of(new TableVersionReq(first.tableNo(),1L),new TableVersionReq(target.tableNo(),0L))),"move");
            var seat=s.getCheck("E","A",check.checkNo()).occupancies().getFirst();
            assertThat(seat.tableNo()).isEqualTo(target.tableNo());assertThat(seat.startedAt()).isEqualTo(sat);
        });
    }
    @Test void transferAndCombineAreAtomicAndRecoverOriginalOperation() {
        run(c -> {
            var f=fixture(c);var first=table(c,"T1");var target=table(c,"T2");var third=table(c,"T3");var s=c.getBean(CheckService.class);
            var check=s.openCheck("E","A","actor",open(first,2,"EXCLUSIVE"),"open").check();
            var old=s.getCheck("E","A",check.checkNo()).occupancies().getFirst();
            var request=new TransferCheckReq(0L,"换到窗边",null,List.of(target.tableNo()),
                    List.of(new TableVersionReq(first.tableNo(),1L),new TableVersionReq(target.tableNo(),0L)));
            var move=s.transferCheck("E","A",check.checkNo(),"actor",request,"move");
            assertThat(s.transferCheck("E","A",check.checkNo(),"actor",request,"move")).isEqualTo(move);
            assertThat(s.getTableOperation("E","A",move.operation().operationNo())).isEqualTo(move);
            assertThat(s.getCheck("E","A",check.checkNo()).check().tableNos()).containsExactly(target.tableNo());
            assertThat(f.sql().queryForObject("SELECT ended_at FROM fnb_table_occupancy WHERE occupancy_no=?",Object.class,old.occupancyNo())).isNotNull();
            var combine=s.combineTables("E","A",check.checkNo(),"actor",new CombineTablesReq(1L,
                    List.of(new TableVersionReq(third.tableNo(),0L)),"增加一桌"),"combine");
            assertThat(s.getTableOperation("E","A",combine.operation().operationNo())).isEqualTo(combine);
            assertThat(s.getCheck("E","A",check.checkNo()).check().tableNos()).containsExactlyInAnyOrder(target.tableNo(),third.tableNo());
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_table_operation",Integer.class)).isEqualTo(2);
        });
    }
    @Test void occupiedOrStaleTargetNeverLosesSourceOccupancy() {
        run(c -> {
            var f=fixture(c);var t=table(c,"T1");var target=table(c,"T2");var s=c.getBean(CheckService.class);
            var check=s.openCheck("E","A","actor",open(t,2,"EXCLUSIVE"),"open").check();
            s.openCheck("E","A","actor",open(target,2,"EXCLUSIVE"),"target");
            var before=s.getCheck("E","A",check.checkNo());
            var req=new TransferCheckReq(0L,"换台",null,List.of(target.tableNo()),
                    List.of(new TableVersionReq(t.tableNo(),1L),new TableVersionReq(target.tableNo(),1L)));
            DiningSessionTest.code(() -> s.transferCheck("E","A",check.checkNo(),"actor",req,"move"),ErrorCode.CONFLICT);
            assertThat(s.getCheck("E","A",check.checkNo())).isEqualTo(before);
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_table_operation",Integer.class)).isZero();
        });
    }
    @Test void noTableCanBeVoidedAndInvalidInputsNeverCreateReceipts() {
        run(c -> {
            var f=fixture(c);var s=c.getBean(CheckService.class);var table=table(c,"T1");
            var fast=s.openCheck("E","A","actor",new OpenCheckReq(List.of(),1,"PREPAY",null,List.of(),"EXCLUSIVE",List.of(),null),"fast").check();
            s.clearCheck("E","A",fast.checkNo(),"actor",new ClearCheckReq(0L,"取消接待",null,List.of()),"void");
            assertThat(s.getCheck("E","A",fast.checkNo()).check().status()).isEqualTo("VOIDED");
            for(var req:List.of(new OpenCheckReq(List.of(table.tableNo()),1,"PREPAY",null,List.of(),"SHARED",List.of(),null),
                    new OpenCheckReq(List.of(table.tableNo(),table.tableNo()),1,"PREPAY",null,List.of(),"SHARED",List.of(),null),
                    new OpenCheckReq(List.of(),0,"PREPAY",null,List.of(),"EXCLUSIVE",List.of(),null),
                    new OpenCheckReq(List.of(),1,"PREPAY",null,List.of(),"OTHER",List.of(),null)))
                DiningSessionTest.code(() -> s.openCheck("E","A","actor",req,"invalid"),ErrorCode.BAD_REQUEST);
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_check",Integer.class)).isOne();
        });
    }
    @Test void eachWriteRollsBackAfterActualOutboxFlush() {
        for(String action:List.of("open","seats","clear","transfer","combine","share")) {
            run(c -> {
                var f=fixture(c);var table=table(c,"T1");var target=table(c,"T2");var s=c.getBean(CheckService.class);
                CheckVO check=action.equals("open")?null:s.openCheck("E","A","actor",open(table,2,"SHARED"),"initial").check();
                var before=new LinkedHashMap<String,List<Map<String,Object>>>();
                for(String name:List.of("fnb_check","fnb_table","fnb_table_occupancy","fnb_seat","fnb_table_operation",
                        "fnb_operation_receipt","sys_idempotent","sys_outbox")) before.put(name,f.sql().queryForList("SELECT * FROM "+name+" ORDER BY id"));
                c.getBean(StorePolicyPublicationTest.Signals.class).afterFlush.set(true);
                assertThatThrownBy(() -> {
                    switch(action) {
                        case "open" -> s.openCheck("E","A","actor",open(table,2,"SHARED"),"fail");
                        case "seats" -> s.saveSeats("E","A",check.checkNo(),"actor",new SaveCheckSeatsReq(0L,3,List.of(),"人数"),"fail");
                        case "clear" -> s.clearCheck("E","A",check.checkNo(),"actor",new ClearCheckReq(0L,"离店",null,
                                List.of(s.getCheck("E","A",check.checkNo()).occupancies().getFirst().occupancyNo())),"fail");
                        case "transfer" -> s.transferCheck("E","A",check.checkNo(),"actor",new TransferCheckReq(0L,"换台",null,
                                List.of(target.tableNo()),List.of(new TableVersionReq(table.tableNo(),1L),new TableVersionReq(target.tableNo(),0L))),"fail");
                        case "combine" -> s.combineTables("E","A",check.checkNo(),"actor",new CombineTablesReq(0L,List.of(new TableVersionReq(target.tableNo(),0L)),"并桌"),"fail");
                        default -> s.openSharedCheck("E","A",table.tableNo(),"actor",new OpenSharedCheckReq(1L,1,"PREPAY"),"fail");
                    }
                }).isInstanceOf(IllegalStateException.class).hasMessage("after-check-event-flush");
                // 开台、拼桌按 ADR-068 修订二先在业务域占桌、再在订单域建账单：订单域失败时订单域整体回滚，
                // 业务域由补偿把本次占台结束、翻台复原（占台与操作记录留痕，桌台版本前进）。
                // 改人数：业务域先按新人数分座，订单域失败后按原人数分回（补偿）。
                boolean compensated=action.equals("open") || action.equals("share") || action.equals("seats");
                // 换台、并台：业务域先挪好占台（不补偿），订单域回滚；同一请求重试补上账单那一步。
                boolean forward=action.equals("transfer") || action.equals("combine");
                for(var entry:before.entrySet()) {
                    if((compensated || forward) && java.util.Set.of("fnb_table","fnb_table_occupancy","fnb_table_operation").contains(entry.getKey())) continue;
                    assertThat(f.sql().queryForList("SELECT * FROM "+entry.getKey()+" ORDER BY id"))
                            .as(action+":"+entry.getKey()).isEqualTo(entry.getValue());
                }
                if(compensated) {
                    assertThat(f.sql().queryForList("SELECT occupancy_no AS OCCUPANCY_NO FROM fnb_table_occupancy WHERE ended_at IS NULL ORDER BY id"))
                            .as(action+":active occupancy").isEqualTo(before.get("fnb_table_occupancy").stream()
                                    .filter(r -> r.get("ENDED_AT")==null).map(r -> Map.of("OCCUPANCY_NO",r.get("OCCUPANCY_NO"))).toList());
                    assertThat(f.sql().queryForList("SELECT table_no AS TABLE_NO,turnover_state AS TURNOVER_STATE FROM fnb_table ORDER BY id"))
                            .as(action+":turnover").isEqualTo(before.get("fnb_table").stream()
                                    .map(r -> Map.of("TABLE_NO",r.get("TABLE_NO"),"TURNOVER_STATE",r.get("TURNOVER_STATE"))).toList());
                }
            });
        }
    }
    @Test @EnabledIfEnvironmentVariable(named="FOOD_TEST_DISPOSABLE",matches="true")
    void concurrentExclusiveOpenHasOneWinner() {
        run(c -> {
            var f=fixture(c);var table=table(c,"T1");var s=c.getBean(CheckService.class);
            var winners=new DiningSessionTest().race(() -> s.openCheck("E","A","actor",open(table,2,"EXCLUSIVE"),"left"),
                    () -> s.openCheck("E","A","actor",open(table,2,"EXCLUSIVE"),"right"));
            assertThat(winners).filteredOn(CheckResultVO.class::isInstance).hasSize(1);
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_check",Integer.class)).isOne();
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_table_occupancy WHERE ended_at IS NULL",Integer.class)).isOne();
        });
    }
    @Test @EnabledIfEnvironmentVariable(named="FOOD_TEST_DISPOSABLE",matches="true")
    void concurrentSharedLastSeatsNeverExceedCapacity() {
        run(c -> {
            var f=fixture(c);var table=table(c,"T1");var s=c.getBean(CheckService.class);
            s.openCheck("E","A","actor",open(table,2,"SHARED"),"initial");
            var result=new DiningSessionTest().race(() -> s.openSharedCheck("E","A",table.tableNo(),"actor",new OpenSharedCheckReq(1L,2,"PREPAY"),"left"),
                    () -> s.openSharedCheck("E","A",table.tableNo(),"actor",new OpenSharedCheckReq(1L,2,"PREPAY"),"right"));
            assertThat(result).filteredOn(CheckResultVO.class::isInstance).hasSize(1);
            assertThat(f.sql().queryForObject("SELECT SUM(seats) FROM fnb_table_occupancy WHERE ended_at IS NULL",Integer.class)).isEqualTo(4);
        });
    }
    @Test @EnabledIfEnvironmentVariable(named="FOOD_TEST_DISPOSABLE",matches="true")
    void concurrentResizeAcrossChecksSharesOneCapacityArbiter() {
        run(c -> {
            var f=fixture(c);var table=table(c,"T1");var s=c.getBean(CheckService.class);
            var one=s.openCheck("E","A","actor",open(table,2,"SHARED"),"one").check();
            var two=s.openSharedCheck("E","A",table.tableNo(),"actor",new OpenSharedCheckReq(1L,1,"PREPAY"),"two").check();
            var result=new DiningSessionTest().race(() -> s.saveSeats("E","A",one.checkNo(),"actor",new SaveCheckSeatsReq(0L,3,List.of(),"加人"),"left"),
                    () -> s.saveSeats("E","A",two.checkNo(),"actor",new SaveCheckSeatsReq(0L,2,List.of(),"加人"),"right"));
            assertThat(result).filteredOn(CheckResultVO.class::isInstance).hasSize(1);
            assertThat(f.sql().queryForObject("SELECT SUM(seats) FROM fnb_table_occupancy WHERE ended_at IS NULL",Integer.class)).isEqualTo(4);
        });
    }
    @Test @EnabledIfEnvironmentVariable(named="FOOD_TEST_DISPOSABLE",matches="true")
    void clearRacingTransferHasOneOperationAndKeepsConsistentOccupancy() {
        run(c -> {
            var f=fixture(c);var table=table(c,"T1");var target=table(c,"T2");var s=c.getBean(CheckService.class);
            var check=s.openCheck("E","A","actor",open(table,2,"EXCLUSIVE"),"initial").check();
            var occ=s.getCheck("E","A",check.checkNo()).occupancies().getFirst();
            var result=new DiningSessionTest().race(() -> s.clearCheck("E","A",check.checkNo(),"actor",new ClearCheckReq(0L,"离店",null,List.of(occ.occupancyNo())),"clear"),
                    () -> s.transferCheck("E","A",check.checkNo(),"actor",new TransferCheckReq(0L,"换台",null,List.of(target.tableNo()),
                            List.of(new TableVersionReq(table.tableNo(),1L),new TableVersionReq(target.tableNo(),0L))),"move"));
            assertThat(result).filteredOn(x -> x instanceof OperationVO || x instanceof OperationResultVO).hasSize(1);
            // 换台先在业务域落占台与 RECOVERING 操作（ADR-068 修订二，不补偿）；输给清台时留下的残留由两个扫描收尾：
            // 操作记为 FAILED（账单已清，不改账单），挪到新桌的占台由清台扫描结束。
            CheckServiceImpl impl=AopTestUtils.getUltimateTargetObject(s);
            // 审计时间按 JVM 本地时间写（部署固定 -Duser.timezone=UTC），扫描按 UTC 算宽限；本机测试时区不一定是 UTC，先把残留做旧
            f.sql().update("UPDATE fnb_table_operation SET updated_at='2000-01-01 00:00:00' WHERE status='RECOVERING'");
            impl.recoverTableOperations(java.time.Duration.ZERO,10);
            impl.recoverClosings(10);
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_table_operation WHERE status='APPLIED'",Integer.class)).isOne();
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_table_operation WHERE status='RECOVERING'",Integer.class)).isZero();
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_table_occupancy WHERE table_no=? AND ended_at IS NULL",Integer.class,table.tableNo())).isZero();
            var after=s.getCheck("E","A",check.checkNo()).check();
            assertThat(after.version()).isEqualTo(1);
            if(!"OPEN".equals(after.status()))
                assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_table_occupancy WHERE check_no=? AND ended_at IS NULL",Integer.class,check.checkNo())).isZero();
        });
    }
    @Test void unknownDraftStatusIsNotProofOfNoWork() {
        run(c -> {
            var f=fixture(c);var table=table(c,"T1");var service=c.getBean(CheckService.class);
            var check=service.openCheck("E","A","actor",open(table,2,"EXCLUSIVE"),"open").check();
            var occupancy=service.getCheck("E","A",check.checkNo()).occupancies().getFirst();
            f.sql().update("INSERT INTO fnb_check_cart(entity_no,check_no,status) VALUES('E',?,NULL)",check.checkNo());
            DiningSessionTest.code(() -> service.clearCheck("E","A",check.checkNo(),"actor",
                    new ClearCheckReq(0L,"离店",null,List.of(occupancy.occupancyNo())),"clear"),ErrorCode.CONFLICT);
        });
    }
    @Test void untradedSeatCanBeRelabeledWithIdentityAndSnapshotHistoryPreserved() {
        run(c -> {
            var f=fixture(c);var table=table(c,"T1");var service=c.getBean(CheckService.class);
            var check=service.openCheck("E","A","actor",new OpenCheckReq(List.of(table.tableNo()),2,"PREPAY",null,
                    List.of(new TableVersionReq(table.tableNo(),0L)),"SHARED",List.of(new SeatReq(null,"1",null)),null),"open").check();
            var original=service.getCheck("E","A",check.checkNo()).seats().getFirst();
            service.saveSeats("E","A",check.checkNo(),"actor",new SaveCheckSeatsReq(0L,2,
                    List.of(new SeatReq(original.seatNo(),"靠窗",null)),"座位改名"),"rename");
            assertThat(service.getCheck("E","A",check.checkNo()).seats())
                    .containsExactly(new SeatReq(original.seatNo(),"靠窗",null));
            var payload=c.getBean(ObjectMapper.class).readTree(f.sql().queryForObject(
                    "SELECT payload FROM sys_outbox WHERE event_type='FOOD_CHECK_CHANGED' ORDER BY id DESC LIMIT 1",String.class));
            assertThat(payload.get("beforeSeats").get(0).get("label").asString()).isEqualTo("1");
            assertThat(payload.get("afterSeats").get(0).get("label").asString()).isEqualTo("靠窗");
        });
    }
    @Test void actionTimeAndBaseAuditFollowPlatformDefaultsInNonUtcJvm() {
        TimeZone previous=TimeZone.getDefault();TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"));
        try {
            run(c -> {
                var f=fixture(c);var table=table(c,"T1");var service=c.getBean(CheckService.class);
                var before=Instant.now().minusSeconds(1);
                var check=service.openCheck("E","A","actor",open(table,2,"EXCLUSIVE"),"open").check();
                var action=service.listActions("E","A",check.checkNo(),null).records().getFirst();
                assertThat(action.occurredAt()).isBetween(before,Instant.now().plusSeconds(1));
                assertThat(action.actorRef()).isEqualTo("actor");
                assertThat(f.sql().queryForObject("SELECT created_by FROM fnb_check",String.class)).isEqualTo("SYSTEM");
            });
        } finally { TimeZone.setDefault(previous); }
    }
    @Test void externalBindingsAndPendingOperationsNeverReleaseLocalResources() {
        for(String binding:List.of("table","claim","pending","target-pending","target-external")) run(c -> {
            var f=fixture(c);var table=table(c,"T1");var target=table(c,"T2");var service=c.getBean(CheckService.class);
            var check=service.openCheck("E","A","actor",open(table,2,"EXCLUSIVE"),"open").check();
            var before=service.getCheck("E","A",check.checkNo());var occ=before.occupancies().getFirst();
            if(binding.equals("table")) f.sql().update("UPDATE fnb_table SET resource_no='EXTERNAL' WHERE table_no=?",table.tableNo());
            if(binding.equals("claim")) f.sql().update("UPDATE fnb_table_occupancy SET resource_claim_no='EXTERNAL' WHERE occupancy_no=?",occ.occupancyNo());
            if(binding.equals("pending")) f.sql().update("INSERT INTO fnb_table_operation(entity_no,store_no,check_no,operation_no,kind,request_key,request_hash,expected_versions,target_scope,status,reason,deleted)"
                    +" VALUES('E','A',?,'PENDING','TRANSFER','pending','hash','{}','{}','CLAIMING','pending',1)",check.checkNo());
            if(binding.startsWith("target-")) f.sql().update("INSERT INTO fnb_table_operation(entity_no,store_no,check_no,target_check_no,operation_no,kind,request_key,request_hash,expected_versions,target_scope,status,reason,resource_operation_ref,deleted)"
                    +" VALUES('E','A','OTHER',?,'TARGET','MERGE','target','hash','{}','{}',?,'target',?,1)",check.checkNo(),
                    binding.equals("target-pending")?"CLAIMING":"APPLIED",binding.equals("target-external")?"EXTERNAL":null);
            var error=binding.equals("pending")||binding.startsWith("target-")?ErrorCode.CONFLICT:ErrorCode.FORBIDDEN;
            DiningSessionTest.code(() -> service.clearCheck("E","A",check.checkNo(),"actor",new ClearCheckReq(0L,"离店",null,List.of(occ.occupancyNo())),"clear"),error);
            DiningSessionTest.code(() -> service.transferCheck("E","A",check.checkNo(),"actor",new TransferCheckReq(0L,"换台",null,
                    List.of(target.tableNo()),List.of(new TableVersionReq(table.tableNo(),1L),new TableVersionReq(target.tableNo(),0L))),"move"),error);
            DiningSessionTest.code(() -> service.saveSeats("E","A",check.checkNo(),"actor",new SaveCheckSeatsReq(0L,3,List.of(),"人数"),"seats"),error);
            DiningSessionTest.code(() -> service.combineTables("E","A",check.checkNo(),"actor",new CombineTablesReq(0L,
                    List.of(new TableVersionReq(target.tableNo(),0L)),"并桌"),"combine"),error);
            assertThat(service.getCheck("E","A",check.checkNo())).isEqualTo(before);
        });
    }
    @Test void pendingOperationQueryReturnsActualStateWithoutInventingAResultVersion() {
        run(c -> {
            var f=fixture(c);var table=table(c,"T1");var service=c.getBean(CheckService.class);
            var check=service.openCheck("E","A","actor",open(table,2,"EXCLUSIVE"),"open").check();
            f.sql().update("INSERT INTO fnb_table_operation(entity_no,store_no,check_no,operation_no,kind,request_key,request_hash,expected_versions,target_scope,status,reason)"
                    +" VALUES('E','A',?,'PENDING','TRANSFER','pending','hash','{}','{}','CLAIMING','pending')",check.checkNo());
            var result=service.getTableOperation("E","A","PENDING").operation();
            assertThat(result.status()).isEqualTo("CLAIMING");assertThat(result.version()).isZero();
            assertThat(result.resultRef()).isEqualTo(check.checkNo());
        });
    }
    @Test void partialClearKeepsRemainingSharedCapacityEqualToParty() {
        run(c -> {
            fixture(c);var a=table(c,"T1");var b=table(c,"T2");var service=c.getBean(CheckService.class);
            var check=service.openCheck("E","A","actor",new OpenCheckReq(List.of(a.tableNo(),b.tableNo()),4,"PREPAY",null,
                    List.of(new TableVersionReq(a.tableNo(),0L),new TableVersionReq(b.tableNo(),0L)),"SHARED",List.of(),null),"open").check();
            var old=service.getCheck("E","A",check.checkNo()).occupancies();
            service.clearCheck("E","A",check.checkNo(),"actor",new ClearCheckReq(0L,"释放一桌",null,List.of(old.getFirst().occupancyNo())),"clear");
            var remaining=service.getCheck("E","A",check.checkNo());
            assertThat(remaining.check().status()).isEqualTo("OPEN");assertThat(remaining.occupancies()).hasSize(1);
            assertThat(remaining.occupancies().getFirst().seats()).isEqualTo(4);
        });
    }
    @Test void partialClearRefusesInsufficientRemainingCapacityAndKeepsAllOccupancy() {
        run(c -> {
            fixture(c);var a=table(c,"T1");var b=table(c,"T2");var service=c.getBean(CheckService.class);
            var check=service.openCheck("E","A","actor",new OpenCheckReq(List.of(a.tableNo(),b.tableNo()),6,"PREPAY",null,
                    List.of(new TableVersionReq(a.tableNo(),0L),new TableVersionReq(b.tableNo(),0L)),"EXCLUSIVE",List.of(),null),"open").check();
            var before=service.getCheck("E","A",check.checkNo());
            DiningSessionTest.code(() -> service.clearCheck("E","A",check.checkNo(),"actor",new ClearCheckReq(0L,"释放一桌",null,
                    List.of(before.occupancies().getFirst().occupancyNo())),"clear"),ErrorCode.CONFLICT);
            assertThat(service.getCheck("E","A",check.checkNo())).isEqualTo(before);
        });
    }
    /**
     * H1：同键请求 A 已占桌、帐单还没提交（回执占位结果为空），B 用同键重试撞到「处理中」。
     * B 不能把 A 的占台当成孤儿补偿掉；A 没完成的交给开台补偿扫描。
     */
    @Test void sameKeyRetryNeverCompensatesAnInFlightOpening() {
        run(c -> {
            var f=fixture(c);var t=table(c,"T1");var s=c.getBean(CheckService.class);var req=open(t,2,"EXCLUSIVE");
            var first=s.openCheck("E","A","actor",req,"open").check();
            // 回到「A 已占桌、帐单与回执结果尚未提交」的时刻。
            f.sql().update("DELETE FROM fnb_check WHERE check_no=?",first.checkNo());
            f.sql().update("UPDATE sys_idempotent SET result_json=NULL");
            assertThatThrownBy(() -> s.openCheck("E","A","actor",req,"open"))
                    .isInstanceOf(ai.neargo.shop.spi.idempotency.RequestIdempotencyPort.ConcurrentRequestException.class);
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_table_occupancy WHERE check_no=? AND ended_at IS NULL",
                    Integer.class,first.checkNo())).isOne();
            assertThat(f.sql().queryForObject("SELECT turnover_state FROM fnb_table",String.class)).isEqualTo("IN_USE");
        });
    }
    /** L4：同一个请求键换了请求内容（人数），不能把原帐单当成功返回。 */
    @Test void sameKeyWithChangedOpeningIsRejected() {
        run(c -> {
            fixture(c);var t=table(c,"T1");var s=c.getBean(CheckService.class);
            s.openCheck("E","A","actor",open(t,2,"EXCLUSIVE"),"open");
            DiningSessionTest.code(() -> s.openCheck("E","A","actor",open(t,3,"EXCLUSIVE"),"open"),ErrorCode.CONFLICT);
        });
    }

    // ---- D 组（审查方案 3.4）----
    static ai.neargo.shop.food.service.impl.CheckServiceImpl impl(CheckService s) {
        return AopTestUtils.getUltimateTargetObject(s);
    }
    TransferCheckReq transfer(TableVO from,TableVO to) {
        return new TransferCheckReq(0L,"换台",null,List.of(to.tableNo()),
                List.of(new TableVersionReq(from.tableNo(),1L),new TableVersionReq(to.tableNo(),0L)));
    }
    /** M3-a：换台的行业步已做、交易步没落时，同一帐单的其他桌台操作一律拒绝；同键重试落地后放行。 */
    @Test void unlandedMoveBlocksOtherTableOperationsUntilItLands() {
        run(c -> {
            var f=fixture(c);var t1=table(c,"T1");var t2=table(c,"T2");var t3=table(c,"T3");var s=c.getBean(CheckService.class);
            var check=s.openCheck("E","A","actor",open(t1,2,"EXCLUSIVE"),"open").check();
            c.getBean(StorePolicyPublicationTest.Signals.class).afterFlush.set(true);
            assertThatThrownBy(() -> s.transferCheck("E","A",check.checkNo(),"actor",transfer(t1,t2),"move"))
                    .hasMessage("after-check-event-flush");
            c.getBean(StorePolicyPublicationTest.Signals.class).afterFlush.set(false);
            assertThat(f.sql().queryForObject("SELECT status FROM fnb_table_operation",String.class)).isEqualTo("RECOVERING");
            // 另一人仍按版本 0 并台：行业步不能叠在没落地的换台上。
            DiningSessionTest.code(() -> s.combineTables("E","A",check.checkNo(),"other",new CombineTablesReq(0L,
                    List.of(new TableVersionReq(t3.tableNo(),0L)),"并桌"),"combine"),ErrorCode.CONFLICT);
            var moved=s.transferCheck("E","A",check.checkNo(),"actor",transfer(t1,t2),"move");
            assertThat(moved.operation().version()).isOne();
            assertThat(f.sql().queryForObject("SELECT status FROM fnb_table_operation",String.class)).isEqualTo("APPLIED");
            s.combineTables("E","A",check.checkNo(),"other",new CombineTablesReq(1L,
                    List.of(new TableVersionReq(t3.tableNo(),0L)),"并桌"),"combine");
            assertThat(s.getCheck("E","A",check.checkNo()).check().version()).isEqualTo(2);
        });
    }
    /** 没人重试的：补做扫描把交易步补上；帐单已不在营业（M3-b）则不改帐单、操作记为失败，占台交给清台扫描。 */
    @Test void tableOperationRecoveryLandsOrFailsUnlandedMoves() {
        run(c -> {
            var f=fixture(c);var t1=table(c,"T1");var t2=table(c,"T2");var t3=table(c,"T3");var t4=table(c,"T4");
            var s=c.getBean(CheckService.class);
            var live=s.openCheck("E","A","actor",open(t1,2,"EXCLUSIVE"),"live").check();
            var voided=s.openCheck("E","A","actor",open(t3,2,"EXCLUSIVE"),"voided").check();
            var signals=c.getBean(StorePolicyPublicationTest.Signals.class);
            signals.afterFlush.set(true);
            assertThatThrownBy(() -> s.transferCheck("E","A",live.checkNo(),"actor",transfer(t1,t2),"m1")).isNotNull();
            assertThatThrownBy(() -> s.transferCheck("E","A",voided.checkNo(),"actor",transfer(t3,t4),"m2")).isNotNull();
            signals.afterFlush.set(false);
            f.sql().update("UPDATE fnb_check SET status='VOIDED',service_state='RELEASED' WHERE check_no=?",voided.checkNo());
            assertThat(impl(s).recoverTableOperations(java.time.Duration.ofMinutes(5),10)).isZero();
            f.sql().update("UPDATE fnb_table_operation SET updated_at=?",
                    java.time.LocalDateTime.now(ZoneOffset.UTC).minusMinutes(10));
            assertThat(impl(s).recoverTableOperations(java.time.Duration.ofMinutes(5),10)).isEqualTo(2);
            assertThat(s.getCheck("E","A",live.checkNo()).check().version()).isOne();
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_operation_receipt WHERE object_no=? AND action='TRANSFER'",
                    Integer.class,live.checkNo())).isOne();
            assertThat(f.sql().queryForObject("SELECT status FROM fnb_table_operation WHERE check_no=?",String.class,live.checkNo()))
                    .isEqualTo("APPLIED");
            assertThat(f.sql().queryForObject("SELECT version FROM fnb_check WHERE check_no=?",Long.class,voided.checkNo())).isZero();
            assertThat(f.sql().queryForObject("SELECT status FROM fnb_table_operation WHERE check_no=?",String.class,voided.checkNo()))
                    .isEqualTo("FAILED");
            // 同键重试已作废帐单的换台：交易步复核帐单不在营业，拒绝且不改帐单。
            DiningSessionTest.code(() -> s.transferCheck("E","A",voided.checkNo(),"actor",transfer(t3,t4),"m2"),ErrorCode.CONFLICT);
            assertThat(f.sql().queryForObject("SELECT version FROM fnb_check WHERE check_no=?",Long.class,voided.checkNo())).isZero();
            assertThat(impl(s).recoverTableOperations(java.time.Duration.ofMinutes(5),10)).isZero();
        });
    }
    /** L1：全量清台的交易步已落、行业步没做完时，同键重试补跑行业步。 */
    @Test void fullClearReplayFinishesTheIndustryStep() {
        run(c -> {
            var f=fixture(c);var t=table(c,"T1");var s=c.getBean(CheckService.class);
            var check=s.openCheck("E","A","actor",open(t,2,"EXCLUSIVE"),"open").check();
            var occ=s.getCheck("E","A",check.checkNo()).occupancies().getFirst();
            var req=new ClearCheckReq(0L,"离店",null,List.of(occ.occupancyNo()));
            s.clearCheck("E","A",check.checkNo(),"actor",req,"clear");
            // 模拟行业步没做：占台还在、操作记录没有、桌台仍在用。
            f.sql().update("UPDATE fnb_table_occupancy SET ended_at=NULL");
            f.sql().update("DELETE FROM fnb_table_operation");
            f.sql().update("UPDATE fnb_table SET turnover_state='IN_USE'");
            f.sql().update("DELETE FROM sys_idempotent");
            s.clearCheck("E","A",check.checkNo(),"actor",req,"clear");
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_table_occupancy WHERE ended_at IS NULL",Integer.class)).isZero();
            assertThat(f.sql().queryForObject("SELECT turnover_state FROM fnb_table",String.class)).isEqualTo("TO_CLEAN");
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_table_operation",Integer.class)).isOne();
        });
    }
    /** L3：行业事务回滚时，桌台空出而撤销的扫码会话也不能撤（撤销放到提交后）。 */
    @Test void industryRollbackKeepsTableGuestSessions() {
        run(c -> {
            var f=fixture(c);var t1=table(c,"T1");var t2=table(c,"T2");var s=c.getBean(CheckService.class);
            var check=s.openCheck("E","A","actor",open(t1,2,"EXCLUSIVE"),"open").check();
            f.sql().update("INSERT INTO fnb_guest_session(entity_no,session_no,store_no,table_no) VALUES('E','GS1','A',?)",t1.tableNo());
            // 同店同类同请求键的操作记录已在（另一张单号）：换台的行业步在最后插操作记录时撞唯一键回滚。
            String requestKey=ai.neargo.shop.food.policy.FoodCommandFingerprint.hash("E","TRANSFER","actor","move");
            f.sql().update("INSERT INTO fnb_table_operation(entity_no,store_no,check_no,operation_no,kind,request_key,status)"
                    +" VALUES('E','A','OTHER','OTHER_OP','TRANSFER',?,'APPLIED')",requestKey);
            assertThatThrownBy(() -> s.transferCheck("E","A",check.checkNo(),"actor",transfer(t1,t2),"move")).isNotNull();
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_table_occupancy WHERE ended_at IS NULL AND table_no=?",
                    Integer.class,t1.tableNo())).isOne();
            assertThat(f.sql().queryForObject("SELECT revoked_at FROM fnb_guest_session WHERE session_no='GS1'",Object.class)).isNull();
        });
    }
    /** L2：改座的交易步失败后补偿分回座位；补偿自己失败（桌已停用）时不掩盖原错误。 */
    @Test void seatCompensationFailureNeverMasksTheOriginalError() {
        run(c -> {
            var f=fixture(c);var t=table(c,"T1");var s=c.getBean(CheckService.class);
            var check=s.openCheck("E","A","actor",open(t,2,"SHARED"),"open").check();
            c.getBean(StorePolicyPublicationTest.Signals.class).afterFlush.set(true);
            BEFORE_FAIL.set(() -> new JdbcTemplate(c.getBean(DataSource.class))
                    .update("UPDATE fnb_table SET status='DISABLED'"));
            assertThatThrownBy(() -> s.saveSeats("E","A",check.checkNo(),"actor",
                    new SaveCheckSeatsReq(0L,3,List.of(),"人数"),"seats")).hasMessage("after-check-event-flush");
            // 停用的桌也要把座位按帐单人数分回去。
            assertThat(f.sql().queryForObject("SELECT seats FROM fnb_table_occupancy WHERE ended_at IS NULL",Integer.class))
                    .isEqualTo(2);
        });
    }

    /** 开台（手持 App 在用）：交易步失败后补偿结束占台；补偿自己失败（行业库出错）时原错误照样抛给店员。 */
    @Test void openingCompensationFailureNeverMasksTheOriginalError() {
        run(c -> {
            fixture(c);var t=table(c,"T1");var s=c.getBean(CheckService.class);
            c.getBean(StorePolicyPublicationTest.Signals.class).afterFlush.set(true);
            BEFORE_FAIL.set(() -> new JdbcTemplate(c.getBean(DataSource.class))
                    .execute("ALTER TABLE fnb_table_occupancy RENAME TO fnb_table_occupancy_gone"));
            assertThatThrownBy(() -> s.openCheck("E","A","actor",open(t,2,"EXCLUSIVE"),"open"))
                    .hasMessage("after-check-event-flush")
                    .satisfies(failure -> assertThat(failure.getSuppressed()).isNotEmpty());
        });
    }

    // ---- G-1 帐单菜品行（TDD-餐饮帐单菜品行）----
    static final ai.neargo.shop.spi.product.GoodsCatalogQueryPort GOODS=new ai.neargo.shop.spi.product.GoodsCatalogQueryPort() {
        @Override public List<GoodsSummary> getGoodsBatch(String entity,String store,List<String> goods) {
            return goods.stream().filter("G1"::equals)
                    .map(g -> new GoodsSummary(g,entity,store,"宫保鸡丁",null,true,"APPROVED",1L)).toList();
        }
        @Override public GoodsFact getGoods(String entity,String store,String goods) { throw new UnsupportedOperationException(); }
    };
    void runWithGoods(ContextConsumer<AssertableApplicationContext> test) {
        runner().withUserConfiguration(StorePolicyPublicationTest.Publication.class,TableServiceTest.Areas.class,
                DiningSessionTest.Sessions.class,Checks.class)
                .withBean(ai.neargo.shop.spi.product.GoodsCatalogQueryPort.class,() -> GOODS).run(test);
    }
    /** 菜品行要用到的四张交易表与制作任务表（夹具里原先只有占位列）。 */
    static void lineTables(Fixture f) {
        f.sql().execute("DROP TABLE fnb_order_line");
        f.sql().execute("DROP TABLE fnb_order_batch");
        f.sql().execute("DROP TABLE fnb_check_batch_membership");
        f.sql().execute("DROP TABLE fnb_check_line_membership");
        f.sql().execute("CREATE TABLE fnb_order_batch (id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                + "tenant_no VARCHAR(32) DEFAULT 'MAIN',entity_no VARCHAR(32),store_no VARCHAR(32),"
                +"batch_no VARCHAR(32),check_no VARCHAR(32),status VARCHAR(24),created_at DATETIME(3),deleted INT DEFAULT 0)");
        f.sql().execute("CREATE TABLE fnb_check_batch_membership (tenant_no VARCHAR(32) DEFAULT 'MAIN',entity_no VARCHAR(32),"
                +"batch_no VARCHAR(32),check_no VARCHAR(32),detached_at DATETIME(3),deleted INT DEFAULT 0)");
        f.sql().execute("CREATE TABLE fnb_order_line (id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                + "tenant_no VARCHAR(32) DEFAULT 'MAIN',entity_no VARCHAR(32),food_line_no VARCHAR(32),"
                +"batch_no VARCHAR(32),goods_no VARCHAR(32),sku_no VARCHAR(32),qty DECIMAL(18,6),unit VARCHAR(16),seat_no VARCHAR(32),"
                +"course_no VARCHAR(32),display_snapshot VARCHAR(2000),unit_amount BIGINT,deleted INT DEFAULT 0)");
        f.sql().execute("CREATE TABLE fnb_check_line_membership (tenant_no VARCHAR(32) DEFAULT 'MAIN',entity_no VARCHAR(32),"
                +"store_no VARCHAR(32) DEFAULT 'A',batch_no VARCHAR(32),check_no VARCHAR(32),"
                +"active_line_no VARCHAR(32),deleted INT DEFAULT 0)");
        f.sql().execute("CREATE TABLE fnb_kitchen_task (tenant_no VARCHAR(32) DEFAULT 'MAIN',entity_no VARCHAR(32),task_no VARCHAR(32),component_no VARCHAR(32),"
                +"task_part_key VARCHAR(32),qty DECIMAL(18,6),"
                +"food_line_no VARCHAR(32),station_no VARCHAR(32) DEFAULT 'S1',task_role VARCHAR(16) DEFAULT 'MAKE',status VARCHAR(16),"
                +"version BIGINT DEFAULT 0,deleted INT DEFAULT 0)");
    }
    static void batch(Fixture f,String batch,String check,String status,int minutesAgo) {
        f.sql().update("INSERT INTO fnb_order_batch(entity_no,store_no,batch_no,check_no,status,created_at) VALUES('E','A',?,?,?,?)",
                batch,check,status,java.time.LocalDateTime.now(ZoneOffset.UTC).minusMinutes(minutesAgo));
    }
    static void line(Fixture f,String line,String batch,String goods,String qty) {
        f.sql().update("INSERT INTO fnb_order_line(entity_no,food_line_no,batch_no,goods_no,sku_no,qty,unit,seat_no,course_no)"
                +" VALUES('E',?,?,?,?,?,'份',NULL,NULL)",line,batch,goods,goods+"-S",new java.math.BigDecimal(qty));
    }
    static void task(Fixture f,String line,String status) {
        f.sql().update("INSERT INTO fnb_kitchen_task(entity_no,task_no,food_line_no,status) VALUES('E',?,?,?)",
                line+"-"+status+"-"+System.nanoTime(),line,status);
    }
    static void task(Fixture f,String taskNo,String line,String station,String role,String status,long version) {
        f.sql().update("INSERT INTO fnb_kitchen_task(entity_no,task_no,food_line_no,station_no,task_role,status,version)"
                +" VALUES('E',?,?,?,?,?,?)",taskNo,line,station,role,status,version);
    }
    /** AC-1、AC-3、AC-4：按下单先后列出当前菜品行，带菜名与出品状态；取消、失败的批次不出现。 */
    @Test void listsCurrentLinesWithNamesAndKitchenStatus() {
        runWithGoods(c -> {
            var f=fixture(c);lineTables(f);var t=table(c,"T1");var s=c.getBean(CheckService.class);
            var check=s.openCheck("E","A","actor",open(t,2,"EXCLUSIVE"),"open").check();
            batch(f,"B1",check.checkNo(),"ACCEPTED",3);batch(f,"B2",check.checkNo(),"PLACING",2);
            batch(f,"B3",check.checkNo(),"CANCELLED",1);batch(f,"B4",check.checkNo(),"FAILED",1);
            line(f,"L1","B1","G1","2");line(f,"L2","B1","G2","1");line(f,"L3","B2","G1","1");
            line(f,"L4","B3","G1","1");line(f,"L5","B4","G1","1");
            task(f,"L1","SERVED");task(f,"L1","VOIDED");task(f,"L2","MAKING");task(f,"L2","QUEUED");
            f.sql().update("UPDATE fnb_order_line SET display_snapshot='{\"note\":\"不要葱\",\"options\":[\"少辣\"],"
                    +"\"orderNote\":\"赶时间\"}' WHERE food_line_no='L1'");
            var result=s.listLines("E","A",check.checkNo());
            assertThat(result.lines().getFirst().options()).containsExactly("少辣");
            assertThat(result.lines().getFirst().note()).isEqualTo("不要葱");
            assertThat(result.lines().getFirst().orderNote()).isEqualTo("赶时间");
            assertThat(result.lines().get(1).options()).isEmpty();
            assertThat(result.checkNo()).isEqualTo(check.checkNo());
            assertThat(result.checkVersion()).isZero();
            assertThat(result.lines()).extracting(l -> l.foodLineNo()).containsExactly("L1","L2","L3");
            var first=result.lines().getFirst();
            assertThat(first.name()).isEqualTo("宫保鸡丁");assertThat(first.qty()).isEqualByComparingTo("2");
            assertThat(first.skuNo()).isEqualTo("G1-S");assertThat(first.unit()).isEqualTo("份");
            assertThat(first.batchStatus()).isEqualTo("ACCEPTED");assertThat(first.orderedAt()).isNotNull();
            assertThat(result.lines()).extracting(l -> l.name()).containsExactly("宫保鸡丁",null,"宫保鸡丁");
            assertThat(result.lines()).extracting(l -> l.kitchenStatus()).containsExactly("SERVED","MAKING","NOT_SENT");
            assertThat(result.lines().get(2).batchStatus()).isEqualTo("PLACING");
        });
    }
    /** AC-6（G-1b）：每行带全部制作任务（含已作废），按任务号排；未送厨为空；汇总状态不变。 */
    @Test void linesCarryTheirKitchenTasks() {
        runWithGoods(c -> {
            var f=fixture(c);lineTables(f);var t=table(c,"T1");var s=c.getBean(CheckService.class);
            var check=s.openCheck("E","A","actor",open(t,2,"EXCLUSIVE"),"open").check();
            batch(f,"B1",check.checkNo(),"ACCEPTED",3);line(f,"L1","B1","G1","2");line(f,"L2","B1","G1","1");
            task(f,"KT2","L1","PASS","PACK","VOIDED",1);task(f,"KT1","L1","HOT","MAKE","SERVED",3);
            var lines=s.listLines("E","A",check.checkNo()).lines();
            assertThat(lines.getFirst().kitchenStatus()).isEqualTo("SERVED");
            assertThat(lines.getFirst().tasks()).containsExactly(
                    new CheckLinesVO.KitchenTaskVO("KT1","HOT","MAKE","SERVED",3,0,null),
                    new CheckLinesVO.KitchenTaskVO("KT2","PASS","PACK","VOIDED",1,0,null));
            assertThat(lines.get(1).tasks()).isEmpty();
            assertThat(lines.get(1).kitchenStatus()).isEqualTo("NOT_SENT");
        });
    }
    /** 桌台明细的任务带催菜次数与最近时间；别的动作、别的商家的同号任务不算 */
    @Test void linesCarryHowOftenAndWhenTheKitchenWasUrged() {
        runWithGoods(c -> {
            var f=fixture(c);lineTables(f);var t=table(c,"T1");var s=c.getBean(CheckService.class);
            KitchenLifecycleAcceptanceTest.table(f.sql(),ai.neargo.shop.food.entity.FnbKitchenEvent.class,"fnb_kitchen_event");
            var check=s.openCheck("E","A","actor",open(t,2,"EXCLUSIVE"),"open").check();
            batch(f,"B1",check.checkNo(),"ACCEPTED",3);line(f,"L1","B1","G1","1");line(f,"L2","B1","G1","1");
            task(f,"KT1","L1","HOT","MAKE","MAKING",1);task(f,"KT2","L2","HOT","MAKE","QUEUED",0);
            kitchenEvent(f,"E","KT1","URGE","2026-12-24T04:01:00");kitchenEvent(f,"E","KT1","URGE","2026-12-24T04:06:00");
            kitchenEvent(f,"E","KT1","START","2026-12-24T04:09:00");kitchenEvent(f,"OTHER","KT2","URGE","2026-12-24T04:09:00");
            var template=c.getBean("foodSqlSessionTemplate",org.mybatis.spring.SqlSessionTemplate.class);
            if(!template.getConfiguration().hasMapper(ai.neargo.shop.food.mapper.FoodMappers.KitchenEventMapper.class))
                template.getConfiguration().addMapper(ai.neargo.shop.food.mapper.FoodMappers.KitchenEventMapper.class);
            ((CheckServiceImpl)org.springframework.test.util.AopTestUtils.getTargetObject(s))
                    .setKitchenEvents(template.getMapper(ai.neargo.shop.food.mapper.FoodMappers.KitchenEventMapper.class));
            var lines=s.listLines("E","A",check.checkNo()).lines();
            assertThat(lines.getFirst().tasks()).containsExactly(new CheckLinesVO.KitchenTaskVO(
                    "KT1","HOT","MAKE","MAKING",1,2,java.time.Instant.parse("2026-12-24T04:06:00Z")));
            assertThat(lines.get(1).tasks()).containsExactly(
                    new CheckLinesVO.KitchenTaskVO("KT2","HOT","MAKE","QUEUED",0,0,null));
        });
    }
    /** 套餐的任务带做的那样、同一份的菜与个数；没装组成表、普通菜的任务不带 */
    @Test void linesNameTheBundleDishOfEachTask() {
        runWithGoods(c -> {
            var f=fixture(c);lineTables(f);var t=table(c,"T1");var s=c.getBean(CheckService.class);
            var check=s.openCheck("E","A","actor",open(t,2,"EXCLUSIVE"),"open").check();
            batch(f,"B1",check.checkNo(),"ACCEPTED",3);line(f,"L1","B1","G1","2");line(f,"L2","B1","G1","1");
            task(f,"KT1","L1","HOT","MAKE","VOIDED",0);task(f,"KT2","L2","HOT","MAKE","QUEUED",0);
            task(f,"KT3","L1","HOT","MAKE","QUEUED",0);
            f.sql().update("UPDATE fnb_kitchen_task SET component_no='CW',task_part_key='CW',qty=6 WHERE task_no='KT1'");
            // KT3 是 KT1 重做一个
            f.sql().update("UPDATE fnb_kitchen_task SET component_no='CW',task_part_key='KT1',qty=1 WHERE task_no='KT3'");
            f.sql().update("UPDATE fnb_order_line SET display_snapshot='{\"selections\":[],\"options\":[\"鸡翅 ×3\",\"红茶\"],\"bundle\":"
                    +"[{\"skuNo\":\"WING\",\"name\":\"鸡翅\",\"qty\":3},{\"skuNo\":\"TEA\",\"name\":\"红茶\",\"qty\":1}]}' WHERE food_line_no='L1'");
            var wing=new ai.neargo.shop.food.entity.FnbOrderComponent();wing.setComponentNo("CW");wing.setFoodLineNo("L1");
            wing.setComponentKind("BUNDLE_INCLUDED");wing.setSkuNo("WING");wing.setQty(new BigDecimal("6"));
            var components=org.mockito.Mockito.mock(ai.neargo.shop.food.mapper.FoodMappers.OrderComponentMapper.class);
            org.mockito.Mockito.when(components.selectList(any())).thenReturn(List.of(wing));
            ((CheckServiceImpl)org.springframework.test.util.AopTestUtils.getTargetObject(s)).setComponents(components);
            var lines=s.listLines("E","A",check.checkNo()).lines();
            var hot=lines.getFirst().tasks().getFirst();
            assertThat(hot.componentTitle()).isEqualTo("鸡翅");assertThat(hot.componentOptionText()).isNull();
            assertThat(hot.bundleItems()).containsExactly("鸡翅","鸡翅","鸡翅","红茶");
            assertThat(hot.status()).as("作废的也带").isEqualTo("VOIDED");
            assertThat(hot.bundleQty()).isEqualByComparingTo("2");assertThat(hot.qty()).isEqualByComparingTo("6");
            var again=lines.getFirst().tasks().get(1);
            assertThat(again.componentTitle()).isEqualTo("鸡翅");assertThat(again.bundleItems()).hasSize(4);
            assertThat(again.bundleQty()).as("重做一个算一份").isEqualByComparingTo("1");assertThat(again.qty()).isEqualByComparingTo("1");
            assertThat(lines.get(1).tasks()).containsExactly(new CheckLinesVO.KitchenTaskVO("KT2","HOT","MAKE","QUEUED",0,0,null));
            org.mockito.Mockito.verify(components,org.mockito.Mockito.times(1)).selectList(any());
        });
    }
    private static void kitchenEvent(Fixture f,String entity,String task,String action,String utc) {
        f.sql().update("INSERT INTO fnb_kitchen_event(tenant_no,entity_no,event_no,task_no,event_type,qty,created_at,version,deleted)"
                +" VALUES('MAIN',?,?,?,?,1,?,0,0)",entity,"EV"+System.nanoTime(),task,action,java.time.LocalDateTime.parse(utc));
    }
    /** 分过份的菜：这桌只列这桌的份与份数，带赠菜编号；没分过为空 */
    @Test void linesListThePortionsOnThisTable() {
        runWithGoods(c -> {
            var f=fixture(c);lineTables(f);var t=table(c,"T1");var s=c.getBean(CheckService.class);
            var check=s.openCheck("E","A","actor",open(t,2,"EXCLUSIVE"),"open").check();
            batch(f,"B1",check.checkNo(),"ACCEPTED",3);line(f,"L1","B1","G1","3");line(f,"L2","B1","G1","1");
            var portions=org.mockito.Mockito.mock(LinePortions.class);
            org.mockito.Mockito.when(portions.load(any(),any())).thenReturn(new LinePortions.Loaded(List.of(
                    portion("P1",check.checkNo(),"G9"),returnedPortion("P2",check.checkNo()),returnedPortion("P3","OTHER"))));
            ((CheckServiceImpl)org.springframework.test.util.AopTestUtils.getTargetObject(s)).setPortions(portions);
            var lines=s.listLines("E","A",check.checkNo()).lines();
            assertThat(lines.getFirst().qty()).as("第三份在别桌").isEqualByComparingTo("2");
            assertThat(lines.getFirst().portions()).extracting(CheckLinesVO.PortionVO::portionNo,CheckLinesVO.PortionVO::giftNo)
                    .containsExactly(org.assertj.core.groups.Tuple.tuple("P1","G9"),org.assertj.core.groups.Tuple.tuple("P2",null));
            assertThat(lines.get(1).qty()).isEqualByComparingTo("1");
            assertThat(lines.get(1).portions()).isEmpty();
            assertThat(lines.getFirst().returnedQty()).as("只算这桌退的").isEqualByComparingTo("1");
        });
    }
    private static LinePortions.Portion portion(String no,String check,String gift) {
        return new LinePortions.Portion(1,no,"B1","L1",check,BigDecimal.ONE,1000,"CNY",BigDecimal.ZERO,BigDecimal.ZERO,BigDecimal.ZERO,gift);
    }
    private static LinePortions.Portion returnedPortion(String no,String check) {
        return new LinePortions.Portion(1,no,"B1","L1",check,BigDecimal.ONE,1000,"CNY",BigDecimal.ONE,BigDecimal.ZERO,BigDecimal.ZERO,null);
    }
    /** AC-7：带点菜时的单价与已核准的退菜份数；没记到单价的行不带，退菜一次查完 */
    @Test void linesCarryTheOrderedPriceAndReturnedQuantity() {
        runWithGoods(c -> {
            var f=fixture(c);lineTables(f);var t=table(c,"T1");var s=c.getBean(CheckService.class);
            var check=s.openCheck("E","A","actor",open(t,2,"EXCLUSIVE"),"open").check();
            batch(f,"B1",check.checkNo(),"ACCEPTED",3);line(f,"L1","B1","G1","3");line(f,"L2","B1","G2","1");
            f.sql().update("UPDATE fnb_order_line SET unit_amount=15500 WHERE food_line_no='L1'");
            var returns=org.mockito.Mockito.mock(ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper.class);
            org.mockito.Mockito.when(returns.returnedMainQtys("E",List.of("L1","L2"))).thenReturn(List.of(
                    new ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper.Cancelled("L1",BigDecimal.TWO)));
            ((CheckServiceImpl)org.springframework.test.util.AopTestUtils.getTargetObject(s)).setReturnItems(returns);
            var lines=s.listLines("E","A",check.checkNo()).lines();
            assertThat(lines).extracting(l -> l.unitPriceMinor()).containsExactly(15500L,null);
            assertThat(lines.getFirst().returnedQty()).isEqualByComparingTo("2");
            assertThat(lines.getLast().returnedQty()).isZero();
            org.mockito.Mockito.verify(returns).returnedMainQtys(any(),any());
        });
    }
    /** AC-2：按当前归属——转走的行不在原帐单，整批转入的批次算在新帐单。 */
    @Test void linesFollowCurrentMembership() {
        runWithGoods(c -> {
            var f=fixture(c);lineTables(f);var t1=table(c,"T1");var t2=table(c,"T2");var s=c.getBean(CheckService.class);
            var a=s.openCheck("E","A","actor",open(t1,2,"EXCLUSIVE"),"a").check();
            var b=s.openCheck("E","A","actor",open(t2,2,"EXCLUSIVE"),"b").check();
            batch(f,"B1",a.checkNo(),"ACCEPTED",3);line(f,"L1","B1","G1","1");line(f,"L2","B1","G1","1");
            f.sql().update("INSERT INTO fnb_check_line_membership(entity_no,check_no,batch_no,active_line_no)"
                    + " VALUES('E',?,'B1','L2')", b.checkNo());
            batch(f,"B2","OTHER_CHECK","ACCEPTED",2);line(f,"L3","B2","G1","1");
            f.sql().update("INSERT INTO fnb_check_batch_membership(entity_no,batch_no,check_no) VALUES('E','B2',?)",a.checkNo());
            assertThat(s.listLines("E","A",a.checkNo()).lines()).extracting(l -> l.foodLineNo()).containsExactly("L1","L3");
            assertThat(s.listLines("E","A",b.checkNo()).lines()).extracting(l -> l.foodLineNo()).containsExactly("L2");
        });
    }
    /** AC-5：别店或不存在的帐单。 */
    @Test void linesOfForeignCheckAreNotFound() {
        runWithGoods(c -> {
            var f=fixture(c);lineTables(f);var t=table(c,"T1");var s=c.getBean(CheckService.class);
            var check=s.openCheck("E","A","actor",open(t,2,"EXCLUSIVE"),"open").check();
            DiningSessionTest.code(() -> s.listLines("E","B",check.checkNo()),ErrorCode.NOT_FOUND);
            DiningSessionTest.code(() -> s.listLines("E","A","NO_SUCH"),ErrorCode.NOT_FOUND);
        });
    }

    @Configuration(proxyBeanMethods=false) static class Checks {
        @Bean
        MapperFactoryBean<CheckMapper> checkMapper(
                @Qualifier("foodSqlSessionTemplate") SqlSessionTemplate t) {
            var m=new MapperFactoryBean<>(CheckMapper.class);
            m.setSqlSessionTemplate(t);return m;
        }
        @Bean
        MapperFactoryBean<TableOccupancyMapper> tableOccupancyMapper(
                @Qualifier("foodSqlSessionTemplate") SqlSessionTemplate t) {
            var m=new MapperFactoryBean<>(TableOccupancyMapper.class);
            m.setSqlSessionTemplate(t);return m;
        }
        @Bean
        MapperFactoryBean<SeatMapper> seatMapper(
                @Qualifier("foodSqlSessionTemplate") SqlSessionTemplate t) {
            var m=new MapperFactoryBean<>(SeatMapper.class);
            m.setSqlSessionTemplate(t);return m;
        }
        @Bean
        MapperFactoryBean<TableOperationMapper> tableOperationMapper(
                @Qualifier("foodSqlSessionTemplate") SqlSessionTemplate t) {
            var m=new MapperFactoryBean<>(TableOperationMapper.class);
            m.setSqlSessionTemplate(t);return m;
        }
        /** 结帐一侧的事实与到店单在别的库，预点单服务经这两个取。 */
        @Bean
        MapperFactoryBean<SettlementMapper> settlementMapper(
                @Qualifier("foodSqlSessionTemplate") SqlSessionTemplate t) {
            var m=new MapperFactoryBean<>(SettlementMapper.class);
            m.setSqlSessionTemplate(t);return m;
        }
        @Bean
        FoodBusinessOperationsMapper foodBusinessOperationsMapper(DataSource source) {
            return new FoodBusinessOperationsMapper(source);
        }
        @Bean
        CheckService checkService(CheckMapper checks,
                TableAreaMapper areas,
                TableMapper tables,
                TableOccupancyMapper occupancy,
                SeatMapper seats,
                TableOperationMapper operations,
                GuestSessionMapper sessions,
                OperationReceiptMapper actions,
                StoreOperationService policies,RequestIdempotencyPort idem,
                @Qualifier("foodOutboxPublisher") OutboxPublisher pub,
                ObjectMapper json,PlatformTransactionManager manager,
                StorePolicyPublicationTest.Signals signals,DataSource source) {
            OutboxPublisher checked=(event,options) -> {
                int before=signals.afterFlush.get() ? new JdbcTemplate(source)
                        .queryForObject("SELECT COUNT(*) FROM sys_outbox",Integer.class):0;
                var result=pub.publish(event,options);
                if(signals.afterFlush.get()) TransactionSynchronizationManager
                        .registerSynchronization(new TransactionSynchronization() {
                            @Override public void beforeCommit(boolean readOnly) {
                                assertThat(new JdbcTemplate(source)
                                        .queryForObject("SELECT COUNT(*) FROM sys_outbox",Integer.class)).isEqualTo(before+1);
                                var hook=BEFORE_FAIL.getAndSet(null);
                                if(hook!=null) hook.run();
                                throw new IllegalStateException("after-check-event-flush");
                            }
                        });
                return result;
            };
            return new CheckServiceImpl(checks,areas,tables,occupancy,seats,operations,
                    // 与生产装配（FoodAutoConfiguration#checkService）一致：交易步失败释放回执占位。
                    sessions,actions,policies,
                    ai.neargo.shop.food.service.support.ReleasingIdempotency.wrap(idem),checked,json,manager,
                    new ai.neargo.shop.food.mapper.FoodIndustryOperationsMapper(source),manager);
        }
    }
}
