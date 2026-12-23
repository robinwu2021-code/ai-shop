package ai.neargo.shop.food.scenario;

import ai.neargo.shop.food.service.impl.TableServiceImpl;
import ai.neargo.shop.food.dto.TableCommands;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.food.dto.CombineTablesReq;
import ai.neargo.shop.food.dto.OpenCheckReq;
import ai.neargo.shop.food.dto.SaveCheckSeatsReq;
import ai.neargo.shop.food.dto.TableVO;
import ai.neargo.shop.food.dto.TableVersionReq;
import ai.neargo.shop.food.dto.TransferCheckReq;
import ai.neargo.shop.food.entity.FnbTable;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.GuestSessionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SeatMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableAreaMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOccupancyMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOperationMapper;
import ai.neargo.shop.food.mapper.ReservationTableMapper;
import ai.neargo.shop.food.service.CheckService;
import ai.neargo.shop.food.service.StoreOperationService;
import ai.neargo.shop.food.service.impl.CheckServiceImpl;
import ai.neargo.shop.food.service.support.UpcomingReservations;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.ThrowableAssert;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.mapper.MapperFactoryBean;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ContextConsumer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/** Real SQL fixtures assert topology moves cannot mutate the source batch or original order bindings. */
class PhysicalTableMoveTest extends FoodWriteGuardFixture {
    final CheckServiceTest helper=new CheckServiceTest();
    void run(ContextConsumer<AssertableApplicationContext> test) {
        runner().withUserConfiguration(StorePolicyPublicationTest.Publication.class,TableServiceTest.Areas.class,
                DiningSessionTest.Sessions.class,CheckServiceTest.Checks.class,ReservationTables.class).run(test);
    }
    Fixture fixture(AssertableApplicationContext c) {
        var f=helper.fixture(c);
        f.sql().execute("CREATE TABLE fnb_reservation(tenant_no VARCHAR(32) DEFAULT 'MAIN',entity_no VARCHAR(32),"
                +"store_no VARCHAR(32),reservation_no VARCHAR(32),start_at DATETIME(3),end_at DATETIME(3),"
                +"status VARCHAR(24),deleted INT DEFAULT 0)");
        f.sql().execute("CREATE TABLE fnb_reservation_table(tenant_no VARCHAR(32) DEFAULT 'MAIN',entity_no VARCHAR(32),"
                +"store_no VARCHAR(32),reservation_no VARCHAR(32),table_no VARCHAR(32),deleted INT DEFAULT 0)");
        f.sql().execute("ALTER TABLE fnb_check_batch_membership ADD COLUMN batch_no VARCHAR(32)");
        f.sql().execute("CREATE TABLE fnb_core_order_binding(entity_no VARCHAR(32),binding_no VARCHAR(32),"
                +"batch_no VARCHAR(32),payment_root_no VARCHAR(32),store_order_no VARCHAR(32),status VARCHAR(24),"
                +"version BIGINT DEFAULT 0,deleted INT DEFAULT 0)");
        f.sql().execute("CREATE TABLE fnb_core_line_allocation(entity_no VARCHAR(32),batch_no VARCHAR(32),"
                +"line_no VARCHAR(32),core_item_no VARCHAR(32),quantity DECIMAL(20,6),version BIGINT DEFAULT 0)");
        return f;
    }
    CheckService service(AssertableApplicationContext c) {
        var service=new CheckServiceImpl(c.getBean(CheckMapper.class),c.getBean(TableAreaMapper.class),
                c.getBean(TableMapper.class),c.getBean(TableOccupancyMapper.class),c.getBean(SeatMapper.class),
                c.getBean(TableOperationMapper.class),c.getBean(GuestSessionMapper.class),c.getBean(OperationReceiptMapper.class),
                c.getBean(StoreOperationService.class),c.getBean(RequestIdempotencyPort.class),
                c.getBean("foodOutboxPublisher",OutboxPublisher.class),c.getBean(ObjectMapper.class),
                c.getBean(PlatformTransactionManager.class),c.getBean(ReservationTableMapper.class),
                new ai.neargo.shop.food.mapper.FoodIndustryOperationsMapper(c.getBean(javax.sql.DataSource.class)),
                c.getBean(PlatformTransactionManager.class));
        // 桌空出来后撤未入单会话归入桌服务；这里不验它，给个替身
        @SuppressWarnings("unchecked")
        var sessions=(org.springframework.beans.factory.ObjectProvider<ai.neargo.shop.food.service.DiningSessionService>)
                org.mockito.Mockito.mock(org.springframework.beans.factory.ObjectProvider.class);
        org.mockito.Mockito.when(sessions.getIfAvailable())
                .thenReturn(org.mockito.Mockito.mock(ai.neargo.shop.food.service.DiningSessionService.class));
        service.setSessionService(sessions);
        return service;
    }
    void postpay(Fixture f,String check) {
        f.sql().update("UPDATE fnb_check SET pay_mode='POSTPAY' WHERE check_no=?",check);
    }
    void bindOriginalOrder(Fixture f,String check) {
        f.sql().update("INSERT INTO fnb_order_batch(entity_no,check_no,batch_no,status) VALUES('E',?,'BATCH','BOUND')",check);
        f.sql().update("INSERT INTO fnb_check_batch_membership(entity_no,check_no,batch_no) VALUES('E',?,'BATCH')",check);
        f.sql().update("INSERT INTO fnb_core_order_binding(entity_no,binding_no,batch_no,payment_root_no,store_order_no,status) "
                +"VALUES('E','BINDING','BATCH','ORIGINAL_PAYMENT_ROOT','ORIGINAL_STORE_ORDER','BOUND')");
        f.sql().update("INSERT INTO fnb_core_line_allocation(entity_no,batch_no,line_no,core_item_no,quantity) "
                +"VALUES('E','BATCH','LINE','ORIGINAL_ITEM',2.000000)");
    }
    Map<String,List<Map<String,Object>>> trade(Fixture f) {
        return Map.of("batch",f.sql().queryForList("SELECT * FROM fnb_order_batch"),
                "membership",f.sql().queryForList("SELECT * FROM fnb_check_batch_membership"),
                "binding",f.sql().queryForList("SELECT * FROM fnb_core_order_binding"),
                "allocation",f.sql().queryForList("SELECT * FROM fnb_core_line_allocation"),
                "settlement",f.sql().queryForList("SELECT * FROM fnb_settlement_item"),
                "returns",f.sql().queryForList("SELECT * FROM fnb_return"),
                "entitlements",f.sql().queryForList("SELECT * FROM fnb_service_entitlement"));
    }
    @Test void sameOrderPostpayTransferAndCombinePreserveRealBindings() {
        run(c -> {
            var f=fixture(c); var first=helper.table(c,"T1"); var target=helper.table(c,"T2");
            var third=helper.table(c,"T3"); var s=service(c);
            var opened=s.openCheck("E","A","actor",helper.open(first,2,"EXCLUSIVE"),"open").check();
            postpay(f,opened.checkNo()); bindOriginalOrder(f,opened.checkNo());
            var original=trade(f); var checkBefore=s.getCheck("E","A",opened.checkNo()).check();
            var request=new TransferCheckReq(0L,"原订单转桌",null,List.of(target.tableNo()),
                    List.of(new TableVersionReq(first.tableNo(),1L),new TableVersionReq(target.tableNo(),0L)));
            var moved=s.transferCheck("E","A",opened.checkNo(),"actor",request,"move");
            assertThat(s.transferCheck("E","A",opened.checkNo(),"actor",request,"move")).isEqualTo(moved);
            assertThat(s.getCheck("E","A",opened.checkNo()).check().tableNos()).containsExactly(target.tableNo());
            s.combineTables("E","A",opened.checkNo(),"actor",new CombineTablesReq(1L,
                    List.of(new TableVersionReq(third.tableNo(),0L)),"原台账加桌"),"combine");
            var after=s.getCheck("E","A",opened.checkNo());
            assertThat(after.check().checkNo()).isEqualTo(checkBefore.checkNo());
            assertThat(after.check().payMode()).isEqualTo("POSTPAY");
            assertThat(after.check().businessDate()).isEqualTo(checkBefore.businessDate());
            assertThat(after.check().partySize()).isEqualTo(checkBefore.partySize());
            assertThat(after.check().tableNos()).containsExactlyInAnyOrder(target.tableNo(),third.tableNo());
            history(c,first.tableNo(),target.tableNo(),third.tableNo());
            assertThat(trade(f)).isEqualTo(original);
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_check",Integer.class)).isOne();
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_table_operation WHERE status='APPLIED'",Integer.class))
                    .isEqualTo(2);
        });
    }
    /** 占用历史：换桌说得出去了哪张，拼桌说得出加了哪张，两者分得开；人数是客人数，不是座位数。 */
    private static void history(AssertableApplicationContext c,String first,String second,String third) {
        var tables=c.getBean(TableServiceImpl.class);
        tables.setOccupancyOperations(provider(CheckServiceTest.tableOps(c,(entity,store,table,actor) -> { })));
        tables.setChecks(provider(c.getBean(CheckMapper.class)));
        var rows=tables.listOccupancies("E","A",new TableCommands.OccupancyList(null,null,null,1,20)).records();
        assertThat(rows).hasSize(4).allSatisfy(row -> assertThat(row.partySize()).isEqualTo(2));
        var left=rows.stream().filter(row -> row.tableNo().equals(first)).findFirst().orElseThrow();
        assertThat(left.movedFrom()).isNull();
        assertThat(left.movedTo().kind()).isEqualTo("TRANSFER");
        assertThat(left.movedTo().tableNo()).isEqualTo(second);
        assertThat(left.movedTo().operatorNo()).isEqualTo("actor");
        var seated=rows.stream().filter(row -> row.tableNo().equals(second)&&"MOVED".equals(row.endReason()))
                .findFirst().orElseThrow();
        assertThat(seated.movedFrom().operationNo()).isEqualTo(left.movedTo().operationNo());
        assertThat(seated.movedFrom().tableNo()).isEqualTo(first);
        assertThat(seated.movedTo().kind()).isEqualTo("COMBINE_TABLES");
        assertThat(seated.movedTo().tableNo()).isNull();
        assertThat(seated.movedTo().tableNos()).containsExactlyInAnyOrder(second,third);
        var added=rows.stream().filter(row -> row.tableNo().equals(third)).findFirst().orElseThrow();
        assertThat(added.movedFrom().kind()).isEqualTo("COMBINE_TABLES");
        assertThat(added.movedFrom().tableNo()).isEqualTo(second);
        assertThat(added.movedTo()).isNull();
    }
    @SuppressWarnings("unchecked")
    private static <T> org.springframework.beans.factory.ObjectProvider<T> provider(T value) {
        var provider=(org.springframework.beans.factory.ObjectProvider<T>)
                org.mockito.Mockito.mock(org.springframework.beans.factory.ObjectProvider.class);
        org.mockito.Mockito.when(provider.getIfAvailable()).thenReturn(value);
        return provider;
    }
    @Test void emptyPostpayCheckCanMoveWithoutCreatingTradeFacts() {
        run(c -> {
            var f=fixture(c); var first=helper.table(c,"T1"); var target=helper.table(c,"T2"); var s=service(c);
            var check=s.openCheck("E","A","actor",helper.open(first,2,"EXCLUSIVE"),"open").check();
            postpay(f,check.checkNo()); var original=trade(f);
            s.transferCheck("E","A",check.checkNo(),"actor",new TransferCheckReq(0L,"后付空台转桌",null,
                    List.of(target.tableNo()),List.of(new TableVersionReq(first.tableNo(),1L),
                            new TableVersionReq(target.tableNo(),0L))),"move");
            assertThat(s.getCheck("E","A",check.checkNo()).check().tableNos()).containsExactly(target.tableNo());
            assertThat(trade(f)).isEqualTo(original);
        });
    }
    @Test void pendingOrNonopenCheckNeverChangesOccupancy() {
        for(String state:List.of("pending","external","SETTLING","STATUS_SETTLING","RELEASED","UNKNOWN_PAY_MODE")) run(c -> {
            var f=fixture(c); var first=helper.table(c,"T1"); var target=helper.table(c,"T2"); var s=service(c);
            var check=s.openCheck("E","A","actor",helper.open(first,2,"EXCLUSIVE"),"open").check();
            postpay(f,check.checkNo()); bindOriginalOrder(f,check.checkNo());
            if(state.equals("pending") || state.equals("external")) {
                f.sql().update("INSERT INTO fnb_table_operation(entity_no,store_no,check_no,target_check_no,operation_no,kind,"
                        +"request_key,request_hash,expected_versions,target_scope,status,reason,resource_operation_ref,deleted) "
                        +"VALUES('E','A','OTHER',?,'PENDING','MERGE','pending','hash','{}','{}',?,'pending',?,1)",
                        check.checkNo(),state.equals("pending")?"CLAIMING":"APPLIED",state.equals("external")?"EXTERNAL":null);
            } else if(state.equals("STATUS_SETTLING")) {
                f.sql().update("UPDATE fnb_check SET status='SETTLING' WHERE check_no=?",check.checkNo());
            } else if(state.equals("UNKNOWN_PAY_MODE")) {
                f.sql().update("UPDATE fnb_check SET pay_mode='OTHER' WHERE check_no=?",check.checkNo());
            } else {
                f.sql().update("UPDATE fnb_check SET service_state=? WHERE check_no=?",state,check.checkNo());
            }
            var before=s.getCheck("E","A",check.checkNo()); var original=trade(f);
            DiningSessionTest.code(() -> s.transferCheck("E","A",check.checkNo(),"actor",new TransferCheckReq(0L,
                    "拒绝待决转桌",null,List.of(target.tableNo()),List.of(new TableVersionReq(first.tableNo(),1L),
                            new TableVersionReq(target.tableNo(),0L))),"move"),ErrorCode.CONFLICT);
            DiningSessionTest.code(() -> s.combineTables("E","A",check.checkNo(),"actor",new CombineTablesReq(0L,
                    List.of(new TableVersionReq(target.tableNo(),0L)),"拒绝待决加桌"),"combine"),ErrorCode.CONFLICT);
            assertThat(s.getCheck("E","A",check.checkNo())).isEqualTo(before);
            assertThat(trade(f)).isEqualTo(original);
        });
    }
    @Test void reservationConflictNeverReleasesSource() {
        run(c -> {
            var f=fixture(c); var first=helper.table(c,"T1"); var target=helper.table(c,"T2"); var s=service(c);
            var check=s.openCheck("E","A","actor",helper.open(first,2,"EXCLUSIVE"),"open").check();
            postpay(f,check.checkNo()); bindOriginalOrder(f,check.checkNo());
            reserve(f,"RSV",target.tableNo(),Instant.now(),"CONFIRMED");
            var before=s.getCheck("E","A",check.checkNo()); var original=trade(f);
            DiningSessionTest.code(() -> s.transferCheck("E","A",check.checkNo(),"actor",new TransferCheckReq(0L,
                    "目标已预约",null,List.of(target.tableNo()),List.of(new TableVersionReq(first.tableNo(),1L),
                            new TableVersionReq(target.tableNo(),0L))),"move"),ErrorCode.FOOD_TABLE_RESERVED);
            assertThat(s.getCheck("E","A",check.checkNo())).isEqualTo(before);
            assertThat(trade(f)).isEqualTo(original);
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_table_operation",Integer.class)).isZero();
        });
    }

    /** 没有预约的客人：离下一笔预约正好 2 小时能坐，差 1 分钟就不能；说出是哪张桌、门店当地几点 */
    @Test void walkInsAreHeldBackOnlyWithinTwoHoursOfTheNearestReservation() {
        run(c -> {
            var f=fixture(c); var table=row(helper.table(c,"T1"));
            f.sql().update("UPDATE ind_store_policy SET timezone='Asia/Taipei'");
            var upcoming=new UpcomingReservations(c.getBean(ReservationTableMapper.class),c.getBean(ObjectMapper.class));
            var now=Instant.parse("2026-12-23T08:00:00Z");
            upcoming.requireFree("E",table,now,null);
            reserve(f,"T1-WEEK",table.getTableNo(),now.plus(Duration.ofDays(7)),"CONFIRMED");
            upcoming.requireFree("E",table,now,null);
            reserve(f,"T1-2H",table.getTableNo(),now.plus(Duration.ofHours(2)),"HELD");
            upcoming.requireFree("E",table,now,null);
            reserved(() -> upcoming.requireFree("E",table,now.plus(Duration.ofMinutes(1)),null),"T1","18:00");

            // 同桌多笔：说最近的那一笔；取消的、已到店的不算
            reserve(f,"T1-OFF",table.getTableNo(),now.plus(Duration.ofMinutes(10)),"CANCELLED");
            reserve(f,"T1-IN",table.getTableNo(),now.plus(Duration.ofMinutes(20)),"ARRIVED");
            reserve(f,"T1-NEAR",table.getTableNo(),now.plus(Duration.ofMinutes(45)),"CONFIRMED");
            reserved(() -> upcoming.requireFree("E",table,now.plus(Duration.ofMinutes(1)),null),"T1","16:45");
            // 过了时间还没来的那笔，结束前仍替他留着
            reserved(() -> upcoming.requireFree("E",table,now.plus(Duration.ofMinutes(60)),null),"T1","16:45");
            // 预约的客人自己到店：只看到自己那笔结束，紧接着的下一笔不挡
            upcoming.requireFree("E",table,now,now.plus(Duration.ofMinutes(45)));
            // 门店自己设的时长：30 分钟时离 45 分钟的预约还早；0 是到了预约时间才拦；写坏了按 2 小时
            hold(f,"RESERVATION_HOLD_MINUTES:30"); upcoming.requireFree("E",table,now.plus(Duration.ofMinutes(15)),null);
            reserved(() -> upcoming.requireFree("E",table,now.plus(Duration.ofMinutes(16)),null),"T1","16:45");
            hold(f,"RESERVATION_HOLD_MINUTES:0"); upcoming.requireFree("E",table,now.plus(Duration.ofMinutes(45)),null);
            reserved(() -> upcoming.requireFree("E",table,now.plus(Duration.ofMinutes(46)),null),"T1","16:45");
            hold(f,"RESERVATION_HOLD_MINUTES:x"); reserved(() -> upcoming.requireFree("E",table,now,null),"T1","16:45");
            reserved(() -> upcoming.requireFree("E",table,now,now.plus(Duration.ofMinutes(46))),"T1","16:45");
        });
    }

    /** 开台、拼桌、换桌、加桌走同一条规则；已经坐着的客人改人数、退掉一张桌，不受后面的预约影响 */
    @Test void everyWayOfTakingATableFollowsTheSameRule() {
        run(c -> {
            var f=fixture(c); var far=helper.table(c,"T1"); var near=helper.table(c,"T2"); var free=helper.table(c,"T3");
            var s=service(c); var now=Instant.now();
            reserve(f,"FAR",far.tableNo(),now.plus(Duration.ofHours(3)),"CONFIRMED");
            reserve(f,"NEAR",near.tableNo(),now.plus(Duration.ofMinutes(119)),"CONFIRMED");
            String at=now.plus(Duration.ofMinutes(119)).toString().substring(11,16);
            reserved(() -> s.openCheck("E","A","actor",helper.open(near,2,"EXCLUSIVE"),"near"),"T2",at);
            reserved(() -> s.openCheck("E","A","actor",helper.open(near,2,"SHARED"),"near-shared"),"T2",at);
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_check",Integer.class)).isZero();

            var check=s.openCheck("E","A","actor",helper.open(far,2,"EXCLUSIVE"),"far").check();
            postpay(f,check.checkNo());
            reserved(() -> s.transferCheck("E","A",check.checkNo(),"actor",new TransferCheckReq(0L,"换桌",null,
                    List.of(near.tableNo()),List.of(new TableVersionReq(far.tableNo(),1L),
                            new TableVersionReq(near.tableNo(),0L))),"move"),"T2",at);
            reserved(() -> s.combineTables("E","A",check.checkNo(),"actor",new CombineTablesReq(0L,
                    List.of(new TableVersionReq(near.tableNo(),0L)),"加桌"),"combine-near"),"T2",at);

            // 坐着坐着，离自己这桌的预约不到 2 小时了
            f.sql().update("UPDATE fnb_reservation SET start_at=? WHERE reservation_no='FAR'",
                    utc(now.plus(Duration.ofMinutes(30))));
            var seats=s.getCheck("E","A",check.checkNo()).seats();
            s.saveSeats("E","A",check.checkNo(),"actor",new SaveCheckSeatsReq(0L,3,seats,"多来一位"),"seats");
            s.combineTables("E","A",check.checkNo(),"actor",new CombineTablesReq(1L,
                    List.of(new TableVersionReq(free.tableNo(),0L)),"加桌"),"combine-free");
            assertThat(s.getCheck("E","A",check.checkNo()).check().tableNos())
                    .containsExactlyInAnyOrder(far.tableNo(),free.tableNo());
        });
    }

    private static void hold(Fixture f,String capability) {
        f.sql().update("UPDATE ind_store_policy SET capabilities=?","[\"GUEST_AUTO_JOIN\",\""+capability+"\"]");
    }
    private static FnbTable row(TableVO table) {
        var row=new FnbTable(); row.setStoreNo("A"); row.setTableNo(table.tableNo());
        row.setCode(table.code()); row.setName(table.name()); return row;
    }
    private static LocalDateTime utc(Instant at) { return LocalDateTime.ofInstant(at,ZoneOffset.UTC); }
    private static void reserve(Fixture f,String number,String table,Instant start,String status) {
        f.sql().update("INSERT INTO fnb_reservation(entity_no,store_no,reservation_no,start_at,end_at,status) "
                +"VALUES('E','A',?,?,?,?)",number,utc(start),utc(start.plus(Duration.ofHours(1))),status);
        f.sql().update("INSERT INTO fnb_reservation_table(entity_no,store_no,reservation_no,table_no) "
                +"VALUES('E','A',?,?)",number,table);
    }
    private static void reserved(ThrowableAssert.ThrowingCallable call,String table,String clock) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,e -> {
            assertThat(e.errorCode()).isEqualTo(ErrorCode.FOOD_TABLE_RESERVED);
            assertThat(e.args()).containsExactly(table,clock);
        });
    }
    @Configuration(proxyBeanMethods=false) static class ReservationTables {
        @Bean MapperFactoryBean<ReservationTableMapper> reservationTables(
                @Qualifier("foodSqlSessionTemplate") SqlSessionTemplate template) {
            var mapper=new MapperFactoryBean<>(ReservationTableMapper.class);
            mapper.setSqlSessionTemplate(template); return mapper;
        }
    }
}
