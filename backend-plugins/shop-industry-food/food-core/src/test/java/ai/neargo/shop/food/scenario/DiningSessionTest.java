package ai.neargo.shop.food.scenario;

import static org.mockito.Mockito.clearInvocations;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mock;
import static org.assertj.core.groups.Tuple.tuple;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import org.springframework.test.util.AopTestUtils;
import ai.neargo.shop.food.service.impl.TableServiceImpl;
import ai.neargo.shop.food.dto.ListTablesQuery;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.common.data.scope.DataScopeSpec;
import ai.neargo.shop.auth.ScopeDim;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.config.FoodDataScopeRegistration;
import ai.neargo.shop.food.dto.AuthorizeCartSessionReq;
import ai.neargo.shop.food.dto.CheckResultVO;
import ai.neargo.shop.food.dto.CheckVO;
import ai.neargo.shop.food.dto.CreateTableReq;
import ai.neargo.shop.food.dto.DiningSessionVO;
import ai.neargo.shop.food.dto.OpenCheckReq;
import ai.neargo.shop.food.dto.RevokeTableTokenReq;
import ai.neargo.shop.food.dto.RotateTableTokenReq;
import ai.neargo.shop.food.dto.SessionCommands;
import ai.neargo.shop.food.dto.SessionRejectionVO;
import ai.neargo.shop.food.dto.StartDiningSessionReq;
import ai.neargo.shop.food.dto.StoreOperationPolicyResultVO;
import ai.neargo.shop.food.dto.StoreSeatingOptions;
import ai.neargo.shop.food.dto.TableTokenVO;
import ai.neargo.shop.food.dto.TableVO;
import ai.neargo.shop.food.dto.WaitingSessionVO;
import ai.neargo.shop.food.entity.FnbCheck;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.GuestSessionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableAreaMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOccupancyMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableTokenMapper;
import ai.neargo.shop.food.service.CheckService;
import ai.neargo.shop.food.service.DiningSessionService;
import ai.neargo.shop.food.service.StoreOperationService;
import ai.neargo.shop.food.service.TableService;
import ai.neargo.shop.food.service.impl.DiningSessionServiceImpl;
import ai.neargo.shop.food.spi.FoodSessionChanged;
import ai.neargo.shop.food.service.support.GuestSessionRenewal;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.ArgumentCaptor;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.mapper.MapperFactoryBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ContextConsumer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class DiningSessionTest extends FoodWriteGuardFixture {
    static final Instant EXPIRY=Instant.now().plus(2,ChronoUnit.HOURS).truncatedTo(ChronoUnit.MILLIS);
    void run(ContextConsumer<AssertableApplicationContext> test) {
        runner().withUserConfiguration(StorePolicyPublicationTest.Publication.class,TableServiceTest.Areas.class,
                Sessions.class).run(test);
    }
    Fixture fixture(AssertableApplicationContext c) {
        var f=new TableConfigurationTest().fixture(c);
        String common="id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_no VARCHAR(32) DEFAULT 'MAIN',entity_no VARCHAR(32),"
                +"created_at DATETIME(3),created_by VARCHAR(32),updated_at DATETIME(3),updated_by VARCHAR(32),"
                +"version BIGINT DEFAULT 0,deleted INT DEFAULT 0,";
        f.sql().execute("CREATE TABLE fnb_table_token ("+common+"token_no VARCHAR(32) UNIQUE,table_no VARCHAR(32),"
                +"token_hash VARBINARY(64) UNIQUE,expires_at DATETIME(3),revoked_at DATETIME(3),revoked_reason VARCHAR(255),"
                +"active_slot TINYINT,UNIQUE(entity_no,table_no,active_slot))");
        f.sql().execute("CREATE TABLE fnb_guest_session ("+common+"party_kind VARCHAR(32),display_name VARCHAR(100),"
                +"issued_by VARCHAR(64),device_generation BIGINT,session_no VARCHAR(32) UNIQUE,check_no VARCHAR(32),"
                +"buyer_no VARCHAR(32),device_no VARCHAR(32),token_hash VARBINARY(64) UNIQUE,expires_at DATETIME(3),"
                +"scope JSON,store_no VARCHAR(32),table_no VARCHAR(32),revoked_at DATETIME(3))");
        return f;
    }
    TableVO table(AssertableApplicationContext c) {
        return c.getBean(TableService.class).createTable("E","A","actor",
                new CreateTableReq("AREA1","T1","四人桌",4,0,null),"table").table();
    }
    /** 桌台列表标有没有桌码：换码后有，到期、吊销后没有；别桌与别家的码不串，一页只查一次。 */
    @Test void tableListTellsWhichTablesHaveALiveCode() {
        run(c -> {
            var f=fixture(c);var tables=c.getBean(TableService.class);var sessions=c.getBean(DiningSessionService.class);
            var coded=table(c);
            var plain=tables.createTable("E","A","actor",new CreateTableReq("AREA1","T9","四人桌",4,1,null),"T9").table();
            var foreign=tables.createTable("E","B","actor",new CreateTableReq("FOREIGN","T8","外店桌",4,0,null),"T8")
                    .table();
            TableServiceImpl impl=AopTestUtils.getUltimateTargetObject(tables);
            assertThat(tables.listTables("E","A",null).records()).extracting(TableVO::hasTableCode)
                    .as("还没生成过桌码").containsOnly(false);
            var mapper=mock(TableTokenMapper.class,delegatesTo(c.getBean(TableTokenMapper.class)));
            impl.setTableTokens(mapper);
            sessions.rotateTableToken("E","A",coded.tableNo(),"actor",new RotateTableTokenReq(EXPIRY,0L),"rotate");
            sessions.rotateTableToken("E","B",foreign.tableNo(),"actor",new RotateTableTokenReq(EXPIRY,0L),"rotate-b");
            clearInvocations(mapper);
            var page=tables.listTables("E","A",new ListTablesQuery(1,20,null,null,null,null));
            assertThat(page.records()).extracting(TableVO::tableNo,TableVO::hasTableCode)
                    .containsExactlyInAnyOrder(tuple(coded.tableNo(),true),tuple(plain.tableNo(),false));
            verify(mapper,times(1)).selectList(any(Wrapper.class));
            f.sql().update("UPDATE fnb_table_token SET expires_at=? WHERE table_no=?",
                    LocalDateTime.of(2026,1,1,0,0),coded.tableNo());
            assertThat(tables.listTables("E","A",null).records()).extracting(TableVO::hasTableCode)
                    .containsOnly(false);
            f.sql().update("UPDATE fnb_table_token SET expires_at=?,revoked_at=?,active_slot=NULL WHERE table_no=?",
                    LocalDateTime.of(2099,1,1,0,0),LocalDateTime.of(2026,1,1,0,0),coded.tableNo());
            assertThat(tables.listTables("E","A",null).records()).extracting(TableVO::hasTableCode)
                    .containsOnly(false);
        });
    }
    @Test void rotatesHashOnlyAndRefusesSecretReplay() {
        run(c -> {
            var f=fixture(c);var t=table(c);var s=c.getBean(DiningSessionService.class);
            var r=new RotateTableTokenReq(EXPIRY,0L);
            var token=s.rotateTableToken("E","A",t.tableNo(),"actor",r,"rotate");
            assertThat(token.token()).isNotBlank();assertThat(token.expiresAt()).isEqualTo(EXPIRY);
            assertThat(s.resolveTableToken(token.token()).storeNo()).isEqualTo("A");
            code(() -> s.rotateTableToken("E","A",t.tableNo(),"actor",r,"rotate"),ErrorCode.CONFLICT);
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_table_token",Integer.class)).isOne();
            assertThat(f.sql().queryForObject("SELECT version FROM fnb_table",Long.class)).isEqualTo(1);
            for(String sql:List.of("SELECT result_json FROM sys_idempotent")) {
                for(String value:f.sql().queryForList(sql,String.class)) assertThat(value).doesNotContain(token.token());
            }
            assertThat(token.toString()).doesNotContain(token.token());
        });
    }
    /** 换码与桌台加版本同一个事务：加版本失败时旧码照用、没有半张新码，同键重试能换成。 */
    @Test void tableVersionFailureKeepsTheOldCodeAndTheSameKeyCanRetry() {
        run(c -> {
            var f=fixture(c);var t=table(c);
            var down=new java.util.concurrent.atomic.AtomicBoolean();
            TableMapper real=c.getBean(TableMapper.class);
            TableMapper failing=(TableMapper)java.lang.reflect.Proxy.newProxyInstance(TableMapper.class.getClassLoader(),
                    new Class<?>[]{TableMapper.class},(proxy,method,args) -> {
                        if(down.get() && "update".equals(method.getName())) throw new IllegalStateException("industry down");
                        try { return method.invoke(real,args); }
                        catch(java.lang.reflect.InvocationTargetException ex) { throw ex.getCause(); }
                    });
            var service=new DiningSessionServiceImpl(c.getBean(TableAreaMapper.class),failing,c.getBean(TableTokenMapper.class),
                    c.getBean(GuestSessionMapper.class),c.getBean(OperationReceiptMapper.class),c.getBean(RequestIdempotencyPort.class),
                    c.getBean(PlatformTransactionManager.class));
            var old=service.rotateTableToken("E","A",t.tableNo(),"actor",new RotateTableTokenReq(EXPIRY,0L),"first");
            down.set(true);
            assertThatThrownBy(() -> service.rotateTableToken("E","A",t.tableNo(),"actor",
                    new RotateTableTokenReq(EXPIRY,1L),"rotate")).hasMessage("industry down");
            assertThat(service.resolveTableToken(old.token()).tableNo()).isEqualTo(t.tableNo());
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_table_token",Integer.class)).isOne();
            assertThat(f.sql().queryForObject("SELECT version FROM fnb_table",Long.class)).isEqualTo(1);
            down.set(false);
            var next=service.rotateTableToken("E","A",t.tableNo(),"actor",new RotateTableTokenReq(EXPIRY,1L),"rotate");
            assertThat(service.resolveTableToken(next.token()).tableNo()).isEqualTo(t.tableNo());
            code(() -> service.resolveTableToken(old.token()),ErrorCode.FOOD_TABLE_CODE_INVALID);
            assertThat(f.sql().queryForObject("SELECT version FROM fnb_table",Long.class)).isEqualTo(2);
        });
    }
    @Test void bootstrapsLimitedSessionAndEndsOnlyTheBearer() {
        run(c -> {
            var f=fixture(c);var t=table(c);var s=c.getBean(DiningSessionService.class);
            var token=s.rotateTableToken("E","A",t.tableNo(),"actor",new RotateTableTokenReq(EXPIRY,0L),"rotate");
            var req=new StartDiningSessionReq(token.token(),null);
            f.sql().update("UPDATE fnb_table SET turnover_state='TO_CLEAN'");
            code(() -> s.startSession("E","A","buyer",req,"dirty"),ErrorCode.CONFLICT);
            f.sql().update("UPDATE fnb_table SET turnover_state='IDLE'");
            var session=s.startSession("E","A","buyer",req,"start");
            assertThat(session.checkNo()).isNull();assertThat(session.expiresAt()).isBefore(EXPIRY);
            assertThat(f.sql().queryForObject("SELECT scope FROM fnb_guest_session",String.class)).contains("TABLE_MENU");
            code(() -> s.startSession("E","B","buyer",req,"wrong"),ErrorCode.NOT_FOUND);
            code(() -> s.startSession("E","A","buyer",req,"start"),ErrorCode.CONFLICT);
            code(() -> s.endSession(session.sessionNo(),"invalid","buyer","end"),ErrorCode.NOT_FOUND);
            code(() -> s.endSession(session.sessionNo(),session.accessToken(),"other","end"),ErrorCode.NOT_FOUND);
            var ended=s.endSession(session.sessionNo(),session.accessToken(),"buyer","end");
            assertThat(ended.operation().status()).isEqualTo("SUCCEEDED");
            assertThat(s.endSession(session.sessionNo(),session.accessToken(),"buyer","end")).isEqualTo(ended);
            assertThat(f.sql().queryForObject("SELECT revoked_at FROM fnb_guest_session",Object.class)).isNotNull();
            for(String value:f.sql().queryForList("SELECT result_json FROM sys_idempotent",String.class))
                assertThat(value).doesNotContain(session.accessToken()).doesNotContain(token.token());
        });
    }
    @Test void checkThatLeftTheTableLosesOnlyItsOwnSessionsAndRepeatIsHarmless() {
        run(c -> {
            var f=fixture(c);var t=table(c);var s=c.getBean(DiningSessionService.class);
            var events=new ArrayList<FoodSessionChanged>();
            ((DiningSessionServiceImpl)s).setSessionEvents((event,options) -> {
                events.add((FoodSessionChanged)event);return null;
            });
            var token=s.rotateTableToken("E","A",t.tableNo(),"actor",new RotateTableTokenReq(EXPIRY,0L),"rotate");
            var seated=s.startSession("E","A",null,new StartDiningSessionReq(token.token(),null),"one");
            var other=s.startSession("E","A",null,new StartDiningSessionReq(token.token(),null),"two");
            f.sql().update("UPDATE fnb_guest_session SET check_no='C1' WHERE session_no=?",seated.sessionNo());
            f.sql().update("UPDATE fnb_guest_session SET check_no='C2' WHERE session_no=?",other.sessionNo());
            assertThat(s.revokeCheckSessions("E","A","C1","SYSTEM")).isOne();
            // 同一个事件再投一次：已撤的不再动
            assertThat(s.revokeCheckSessions("E","A","C1","SYSTEM")).isZero();
            assertThat(f.sql().queryForList("SELECT session_no FROM fnb_guest_session WHERE revoked_at IS NULL",
                    String.class)).containsExactly(other.sessionNo());
            // M10 P1：两人扫码入桌各一条（还没有预点单，按桌归集）；撤到了才发一条，重投撤到零条不再发
            assertThat(events).extracting(FoodSessionChanged::action,FoodSessionChanged::checkNo,
                    FoodSessionChanged::aggregateId).containsExactly(tuple("JOINED",null,t.tableNo()),
                    tuple("JOINED",null,t.tableNo()),tuple("REVOKED","C1","C1"));
        });
    }
    /** 给入桌服务接上只读的预点单、占台，以及门店设定与预点单服务的替身。 */
    private Seated seated(AssertableApplicationContext c,Fixture f,String payPolicy,String... options) {
        f.sql().execute("ALTER TABLE fnb_table_occupancy ADD COLUMN check_no VARCHAR(32)");
        var template=c.getBean("foodSqlSessionTemplate",SqlSessionTemplate.class);
        for(var type:List.of(CheckMapper.class,TableOccupancyMapper.class))
            if(!template.getConfiguration().hasMapper(type)) template.getConfiguration().addMapper(type);
        // 建表要用实体的表信息，得先登记 Mapper
        DiningChannelNativeSourceTest.create(f,FnbCheck.class);
        var service=(DiningSessionServiceImpl)c.getBean(DiningSessionService.class);
        service.setCheckReads(template.getMapper(CheckMapper.class),template.getMapper(TableOccupancyMapper.class));
        var policies=mock(StoreOperationService.class);var checks=mock(CheckService.class);
        when(policies.getPolicy(eq("E"),eq("A"),any())).thenReturn(
                new StoreOperationPolicyResultVO("P","UTC",0,payPolicy,List.of(options),1L));
        @SuppressWarnings("unchecked") var policyProvider=(ObjectProvider<StoreOperationService>)mock(ObjectProvider.class);
        @SuppressWarnings("unchecked") var checkProvider=(ObjectProvider<CheckService>)mock(ObjectProvider.class);
        when(policyProvider.getIfAvailable()).thenReturn(policies);when(checkProvider.getIfAvailable()).thenReturn(checks);
        service.setSeating(policyProvider,checkProvider);
        return new Seated(service,policies,checks);
    }
    private record Seated(DiningSessionServiceImpl service,StoreOperationService policies,CheckService checks) { }
    private static void openCheckAt(Fixture f,String table,String check) {
        f.sql().update("INSERT INTO fnb_check(entity_no,store_no,check_no,status,version,deleted) VALUES('E','A',?,'OPEN',0,0)",check);
        f.sql().update("INSERT INTO fnb_table_occupancy(entity_no,table_no,occupancy_no,check_no) VALUES('E',?,?,?)",
                table,"O-"+check,check);
    }
    @Test void scanTellsTheGuestWhetherTheyJoinedMustWaitOrFoundAnEmptyTable() {
        run(c -> {
            var f=fixture(c);var t=table(c);var s=seated(c,f,"POSTPAY");
            var token=s.service().rotateTableToken("E","A",t.tableNo(),"actor",new RotateTableTokenReq(EXPIRY,0L),"rotate");
            var req=new StartDiningSessionReq(token.token(),null);
            var empty=s.service().startSession("E","A",null,req,"empty");
            assertThat(empty.scene()).isEqualTo("POSTPAY");assertThat(empty.joinResult()).isEqualTo("NO_CHECK");
            assertThat(empty.canOpenCheck()).isFalse();assertThat(empty.checkNo()).isNull();
            // 桌上有预点单、门店没开自动加入：等店员确认（原来的行为）
            openCheckAt(f,t.tableNo(),"C1");
            var waiting=s.service().startSession("E","A",null,req,"waiting");
            assertThat(waiting.joinResult()).isEqualTo("WAITING_STAFF");assertThat(waiting.checkNo()).isNull();
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_guest_session WHERE check_no IS NOT NULL",
                    Integer.class)).isZero();
        });
    }
    @Test void autoJoinSeatsTheGuestOnTheOnlyOpenCheckButNotOnASharedTable() {
        run(c -> {
            var f=fixture(c);var t=table(c);var s=seated(c,f,"POSTPAY",StoreSeatingOptions.GUEST_AUTO_JOIN);
            var token=s.service().rotateTableToken("E","A",t.tableNo(),"actor",new RotateTableTokenReq(EXPIRY,0L),"rotate");
            var req=new StartDiningSessionReq(token.token(),null);
            openCheckAt(f,t.tableNo(),"C1");
            var joined=s.service().startSession("E","A",null,req,"joined");
            assertThat(joined.joinResult()).isEqualTo("JOINED");assertThat(joined.checkNo()).isEqualTo("C1");
            assertThat(f.sql().queryForObject("SELECT scope FROM fnb_guest_session WHERE session_no=?",String.class,
                    joined.sessionNo())).contains("CHECK_CART");
            // 预点单没有被动过：入桌只读它
            assertThat(f.sql().queryForObject("SELECT version FROM fnb_check WHERE check_no='C1'",Long.class)).isZero();
            // 拼桌有两张开着的预点单时没法替顾客选
            f.sql().update("UPDATE fnb_check SET status='OPEN' WHERE check_no='C1'");
            openCheckAt(f,t.tableNo(),"C2");
            var shared=s.service().startSession("E","A",null,req,"shared");
            assertThat(shared.joinResult()).isEqualTo("WAITING_STAFF");assertThat(shared.checkNo()).isNull();
        });
    }
    @Test void aTableBeingSettledOrPaidButStillSeatedIsNotOfferedAsEmpty() {
        run(c -> {
            var f=fixture(c);var t=table(c);
            var s=seated(c,f,"POSTPAY",StoreSeatingOptions.GUEST_AUTO_JOIN,StoreSeatingOptions.GUEST_OPEN_CHECK);
            var token=s.service().rotateTableToken("E","A",t.tableNo(),"actor",new RotateTableTokenReq(EXPIRY,0L),"rotate");
            var req=new StartDiningSessionReq(token.token(),null);
            openCheckAt(f,t.tableNo(),"C1");
            for(var status:List.of("SETTLING","CLOSED")) {
                f.sql().update("UPDATE fnb_check SET status=? WHERE check_no='C1'",status);
                var busy=s.service().startSession("E","A",null,req,status);
                assertThat(busy.joinResult()).as(status).isEqualTo("TABLE_BUSY");
                assertThat(busy.canOpenCheck()).as(status).isFalse();assertThat(busy.checkNo()).isNull();
            }
            // 人走了、占用结束：又是空桌，可以开台
            f.sql().update("UPDATE fnb_table_occupancy SET ended_at=NOW(3) WHERE check_no='C1'");
            var empty=s.service().startSession("E","A",null,req,"empty");
            assertThat(empty.joinResult()).isEqualTo("NO_CHECK");assertThat(empty.canOpenCheck()).isTrue();
        });
    }
    @Test void prepayStoreDoesNotLookForACheck() {
        run(c -> {
            var f=fixture(c);var t=table(c);var s=seated(c,f,"PREPAY",StoreSeatingOptions.GUEST_AUTO_JOIN);
            var token=s.service().rotateTableToken("E","A",t.tableNo(),"actor",new RotateTableTokenReq(EXPIRY,0L),"rotate");
            openCheckAt(f,t.tableNo(),"C1");
            var session=s.service().startSession("E","A",null,new StartDiningSessionReq(token.token(),null),"prepay");
            assertThat(session.scene()).isEqualTo("PREPAY");assertThat(session.joinResult()).isNull();
            assertThat(session.checkNo()).isNull();assertThat(session.canOpenCheck()).isFalse();
            // 先付会话能用桌车：同桌的人共用一辆（TDD-餐饮先付堂食 §2.1）
            assertThat(f.sql().queryForObject("SELECT scope FROM fnb_guest_session WHERE session_no=?",String.class,
                    session.sessionNo())).contains("TABLE_CART");
            assertThat(s.service().tableCartSessions("E","A",t.tableNo())).containsExactly(session.sessionNo());
            assertThat(s.service().tableCartSessions("E","A","NO_SUCH_TABLE")).isEmpty();
        });
    }
    @Test void firstGuestOpensTheCheckOnlyWhenTheStoreAllowsIt() {
        run(c -> {
            var f=fixture(c);var t=table(c);var s=seated(c,f,"POSTPAY");
            var token=s.service().rotateTableToken("E","A",t.tableNo(),"actor",new RotateTableTokenReq(EXPIRY,0L),"rotate");
            var session=s.service().startSession("E","A",null,new StartDiningSessionReq(token.token(),null),"start");
            assertThat(session.canOpenCheck()).isFalse();
            code(() -> s.service().openCheck(session.sessionNo(),session.accessToken(),null,2,"open"),ErrorCode.FORBIDDEN);
            verifyNoInteractions(s.checks());
        });
    }
    @Test void firstGuestOpenCheckIsTwoRetryableStepsAndLeavesNoHalfSeatedSession() {
        run(c -> {
            var f=fixture(c);var t=table(c);var s=seated(c,f,"POSTPAY",StoreSeatingOptions.GUEST_OPEN_CHECK);
            var token=s.service().rotateTableToken("E","A",t.tableNo(),"actor",new RotateTableTokenReq(EXPIRY,0L),"rotate");
            var session=s.service().startSession("E","A",null,new StartDiningSessionReq(token.token(),null),"start");
            assertThat(session.joinResult()).isEqualTo("NO_CHECK");assertThat(session.canOpenCheck()).isTrue();
            code(() -> s.service().openCheck(session.sessionNo(),"wrong-token",null,2,"open"),ErrorCode.NOT_FOUND);
            // 开台那一步失败（比如桌刚被别人占了）：会话原样不动，可以重新扫码
            when(s.checks().openCheck(eq("E"),eq("A"),eq(session.sessionNo()),any(),eq("open")))
                    .thenThrow(BizException.of(ErrorCode.CONFLICT))
                    .thenReturn(new CheckResultVO(new CheckVO("C9","A",LocalDate.now(),"OPEN","POSTPAY",2,
                            List.of(t.tableNo()),0L)));
            code(() -> s.service().openCheck(session.sessionNo(),session.accessToken(),null,2,"open"),ErrorCode.CONFLICT);
            assertThat(f.sql().queryForObject("SELECT check_no FROM fnb_guest_session WHERE session_no=?",String.class,
                    session.sessionNo())).isNull();
            var opened=s.service().openCheck(session.sessionNo(),session.accessToken(),null,2,"open");
            assertThat(opened.checkNo()).isEqualTo("C9");
            var request=ArgumentCaptor.forClass(OpenCheckReq.class);
            verify(s.checks(),times(2)).openCheck(eq("E"),eq("A"),eq(session.sessionNo()),request.capture(),eq("open"));
            assertThat(request.getValue().tableNos()).containsExactly(t.tableNo());
            assertThat(request.getValue().payMode()).isEqualTo("POSTPAY");
            assertThat(request.getValue().partySize()).isEqualTo(2);
            assertThat(f.sql().queryForObject("SELECT scope FROM fnb_guest_session WHERE session_no=?",String.class,
                    session.sessionNo())).contains("CHECK_CART");
            // 已经入桌的会话再调一次：直接返回，不再开台
            assertThat(s.service().openCheck(session.sessionNo(),session.accessToken(),null,2,"again").checkNo())
                    .isEqualTo("C9");
            verify(s.checks(),times(2)).openCheck(any(),any(),any(),any(),any());
        });
    }
    private static String scan(DiningSessionServiceImpl s,TableTokenVO token,String key) {
        return s.startSession("E","A",null,new StartDiningSessionReq(token.token(),null),key).sessionNo();
    }
    /** H2 把写进 JSON 列的文本读回成带引号的字符串，授权认不出范围；换成文本列，MySQL 不用换。 */
    private static void readableScope(Fixture f) {
        if(!"true".equals(System.getenv("FOOD_TEST_DISPOSABLE")))
            f.sql().execute("ALTER TABLE fnb_guest_session ALTER COLUMN scope VARCHAR(255)");
    }
    private static final SessionCommands.WaitingList FIRST_PAGE=new SessionCommands.WaitingList(null,null);
    @Test void waitingListShowsOnlyThisStoresLiveUnseatedGuestsOldestFirst() {
        run(c -> {
            var f=fixture(c);var t=table(c);var s=seated(c,f,"POSTPAY").service();
            var token=s.rotateTableToken("E","A",t.tableNo(),"actor",new RotateTableTokenReq(EXPIRY,0L),"rotate");
            readableScope(f);var before=Instant.now().minusSeconds(1);
            // 桌上还没开台也算在等；开了台、没开自动加入，同样在等
            String first=scan(s,token,"first");
            openCheckAt(f,t.tableNo(),"C1");
            String second=scan(s,token,"second");String expired=scan(s,token,"expired");
            f.sql().update("UPDATE fnb_guest_session SET expires_at='2000-01-01 00:00:00' WHERE session_no=?",expired);
            var page=s.waitingSessions("E","A",FIRST_PAGE);
            assertThat(page.total()).isEqualTo(2);
            assertThat(page.records()).extracting(WaitingSessionVO::sessionNo).containsExactly(first,second);
            assertThat(page.records()).allSatisfy(row -> {
                assertThat(row.tableNo()).isEqualTo(t.tableNo());assertThat(row.version()).isZero();
                assertThat(row.waitingSince()).isBetween(before,Instant.now().plusSeconds(1));
            });
            var rest=s.waitingSessions("E","A",new SessionCommands.WaitingList(2,1));
            assertThat(rest.records()).extracting(WaitingSessionVO::sessionNo).containsExactly(second);
            // 别的门店、别的主体看不到
            assertThat(s.waitingSessions("E","B",FIRST_PAGE).records()).isEmpty();
            assertThat(s.waitingSessions("F","A",FIRST_PAGE).records()).isEmpty();
            // 放行后离开列表
            s.authorizeSession("E","A","C1","staff",new AuthorizeCartSessionReq(first,0L),"grant");
            assertThat(s.waitingSessions("E","A",FIRST_PAGE).records()).extracting(WaitingSessionVO::sessionNo)
                    .containsExactly(second);
        });
    }
    @Test void prepayGuestsNeedNoApprovalSoTheyAreNeitherListedNorRejected() {
        run(c -> {
            var f=fixture(c);var t=table(c);var s=seated(c,f,"PREPAY").service();
            var token=s.rotateTableToken("E","A",t.tableNo(),"actor",new RotateTableTokenReq(EXPIRY,0L),"rotate");
            String session=scan(s,token,"scan");
            assertThat(s.waitingSessions("E","A",FIRST_PAGE).records()).isEmpty();
            code(() -> s.rejectSession("E","A","staff",new SessionCommands.Reject(session,0L),"reject"),ErrorCode.NOT_FOUND);
        });
    }
    @Test void rejectedGuestCannotBeSeatedAndRepeatedRejectionReturnsTheSameResult() {
        run(c -> {
            var f=fixture(c);var t=table(c);var s=seated(c,f,"POSTPAY",StoreSeatingOptions.GUEST_OPEN_CHECK).service();
            var token=s.rotateTableToken("E","A",t.tableNo(),"actor",new RotateTableTokenReq(EXPIRY,0L),"rotate");
            var guest=s.startSession("E","A",null,new StartDiningSessionReq(token.token(),null),"scan");
            openCheckAt(f,t.tableNo(),"C1");
            var events=new ArrayList<FoodSessionChanged>();
            s.setSessionEvents((event,options) -> { events.add((FoodSessionChanged)event);return null; });
            var req=new SessionCommands.Reject(guest.sessionNo(),0L);
            // 别的门店拒绝不了；版本不符要先刷新列表
            code(() -> s.rejectSession("E","B","staff",req,"other-store"),ErrorCode.NOT_FOUND);
            code(() -> s.rejectSession("E","A","staff",new SessionCommands.Reject(guest.sessionNo(),3L),"stale"),
                    ErrorCode.CONFLICT);
            var rejected=s.rejectSession("E","A","staff",req,"reject");
            assertThat(rejected).isEqualTo(new SessionRejectionVO(guest.sessionNo(),1L,"REJECTED"));
            assertThat(s.rejectSession("E","A","staff",req,"reject")).isEqualTo(rejected);
            assertThat(s.rejectSession("E","A","another",req,"again")).isEqualTo(rejected);
            assertThat(events).containsExactly(
                    new FoodSessionChanged("E","A",null,t.tableNo(),guest.sessionNo(),"REJECTED"));
            assertThat(f.sql().queryForList("SELECT operator_no FROM fnb_operation_receipt WHERE action='REJECT_SESSION'",
                    String.class)).containsExactly("staff");
            assertThat(s.waitingSessions("E","A",FIRST_PAGE).records()).isEmpty();
            code(() -> s.authorizeSession("E","A","C1","staff",
                    new AuthorizeCartSessionReq(guest.sessionNo(),1L),"grant"),ErrorCode.NOT_FOUND);
            code(() -> s.openCheck(guest.sessionNo(),guest.accessToken(),null,2,"open"),ErrorCode.NOT_FOUND);
            // 重新扫码是新的一次，又会出现在列表里
            String again=scan(s,token,"rescan");
            assertThat(s.waitingSessions("E","A",FIRST_PAGE).records()).extracting(WaitingSessionVO::sessionNo)
                    .containsExactly(again);
        });
    }
    @Test void onlyALiveWaitingSessionCanBeRejected() {
        run(c -> {
            var f=fixture(c);var t=table(c);var s=seated(c,f,"POSTPAY").service();
            var token=s.rotateTableToken("E","A",t.tableNo(),"actor",new RotateTableTokenReq(EXPIRY,0L),"rotate");
            openCheckAt(f,t.tableNo(),"C1");readableScope(f);
            String seatedGuest=scan(s,token,"seated");String expired=scan(s,token,"expired");
            s.authorizeSession("E","A","C1","staff",new AuthorizeCartSessionReq(seatedGuest,0L),"grant");
            code(() -> s.rejectSession("E","A","staff",new SessionCommands.Reject(seatedGuest,1L),"r1"),ErrorCode.CONFLICT);
            f.sql().update("UPDATE fnb_guest_session SET expires_at='2000-01-01 00:00:00' WHERE session_no=?",expired);
            code(() -> s.rejectSession("E","A","staff",new SessionCommands.Reject(expired,0L),"r2"),ErrorCode.NOT_FOUND);
            String left=scan(s,token,"left");
            assertThat(s.revokeUnseatedSessions("E","A",t.tableNo(),"SYSTEM")).isEqualTo(2);
            // 因清台撤掉的不冒充「已拒绝」
            code(() -> s.rejectSession("E","A","staff",new SessionCommands.Reject(left,0L),"r3"),ErrorCode.NOT_FOUND);
            code(() -> s.rejectSession("E","A","staff",new SessionCommands.Reject("NOPE",0L),"r4"),ErrorCode.NOT_FOUND);
        });
    }
    @Test @EnabledIfEnvironmentVariable(named="FOOD_TEST_DISPOSABLE",matches="true")
    void approvalRacingRejectionHasOneWinner() {
        run(c -> {
            var f=fixture(c);var t=table(c);var s=seated(c,f,"POSTPAY").service();
            var token=s.rotateTableToken("E","A",t.tableNo(),"actor",new RotateTableTokenReq(EXPIRY,0L),"rotate");
            openCheckAt(f,t.tableNo(),"C1");
            String guest=scan(s,token,"scan");
            var result=race(() -> s.authorizeSession("E","A","C1","one",new AuthorizeCartSessionReq(guest,0L),"grant"),
                    () -> s.rejectSession("E","A","two",new SessionCommands.Reject(guest,0L),"reject"));
            assertThat(result).filteredOn(ErrorCode.class::isInstance).hasSize(1);
            assertThat(f.sql().queryForObject("SELECT version FROM fnb_guest_session",Long.class)).isOne();
        });
    }
    @Test @EnabledIfEnvironmentVariable(named="FOOD_TEST_DISPOSABLE",matches="true")
    void twoStaffRejectingAtOnceGetTheSameResult() {
        run(c -> {
            var f=fixture(c);var t=table(c);var s=seated(c,f,"POSTPAY").service();
            var token=s.rotateTableToken("E","A",t.tableNo(),"actor",new RotateTableTokenReq(EXPIRY,0L),"rotate");
            String guest=scan(s,token,"scan");var expected=new SessionRejectionVO(guest,1L,"REJECTED");
            assertThat(race(() -> s.rejectSession("E","A","one",new SessionCommands.Reject(guest,0L),"left"),
                    () -> s.rejectSession("E","A","two",new SessionCommands.Reject(guest,0L),"right")))
                    .containsExactly(expected,expected);
        });
    }
    @Test void rotationRevokesOldCodesAndSessionsAtomically() {
        run(c -> {
            var f=fixture(c);var t=table(c);var s=c.getBean(DiningSessionService.class);
            var old=s.rotateTableToken("E","A",t.tableNo(),"actor",new RotateTableTokenReq(EXPIRY,0L),"one");
            s.startSession("E","A",null,new StartDiningSessionReq(old.token(),null),"session");
            var next=s.rotateTableToken("E","A",t.tableNo(),"actor",new RotateTableTokenReq(EXPIRY,1L),"two");
            code(() -> s.resolveTableToken(old.token()),ErrorCode.FOOD_TABLE_CODE_INVALID);
            assertThat(s.resolveTableToken(next.token()).tableNo()).isEqualTo(t.tableNo());
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_guest_session WHERE revoked_at IS NULL",Integer.class)).isZero();
            var result=s.revokeTableToken("E","A",t.tableNo(),"actor",new RevokeTableTokenReq(2L,"撤销"),"revoke");
            assertThat(s.revokeTableToken("E","A",t.tableNo(),"actor",new RevokeTableTokenReq(2L,"撤销"),"revoke")).isEqualTo(result);
            code(() -> s.resolveTableToken(next.token()),ErrorCode.FOOD_TABLE_CODE_INVALID);
        });
    }
    @Test void rejectsExpiredDisabledForeignAndUnverifiedDevice() {
        run(c -> {
            var f=fixture(c);var t=table(c);var s=c.getBean(DiningSessionService.class);
            code(() -> s.rotateTableToken("E","B",t.tableNo(),"actor",new RotateTableTokenReq(EXPIRY,0L),"x"),ErrorCode.NOT_FOUND);
            code(() -> s.rotateTableToken("E","A",t.tableNo(),"actor",new RotateTableTokenReq(Instant.EPOCH,0L),"x"),ErrorCode.BAD_REQUEST);
            code(() -> s.rotateTableToken("E","A",t.tableNo(),"actor",new RotateTableTokenReq(Instant.MAX,0L),"x"),ErrorCode.BAD_REQUEST);
            var token=s.rotateTableToken("E","A",t.tableNo(),"actor",new RotateTableTokenReq(EXPIRY,0L),"rotate");
            code(() -> s.startSession("E","A",null,new StartDiningSessionReq(token.token(),"claimed-device"),"x"),ErrorCode.FORBIDDEN);
            code(() -> s.resolveTableToken("ft_not-ours"),ErrorCode.NOT_FOUND);
            f.sql().update("UPDATE fnb_table SET status='DISABLED'");
            code(() -> s.resolveTableToken(token.token()),ErrorCode.FOOD_TABLE_CODE_INVALID);
            f.sql().update("UPDATE fnb_table SET status='ACTIVE'");
            f.sql().update("UPDATE fnb_table_token SET expires_at='2000-01-01 00:00:00'");
            code(() -> s.resolveTableToken(token.token()),ErrorCode.FOOD_TABLE_CODE_INVALID);
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_guest_session",Integer.class)).isZero();
        });
    }
    @Test void failuresAfterAuditFlushRollBackEveryCredentialMutation() {
        for(String action:List.of("rotate","start","revoke","end")) {
            run(c -> {
                var f=fixture(c);var t=table(c);var service=c.getBean(DiningSessionService.class);
                TableTokenVO token=null;DiningSessionVO session=null;
                if(!action.equals("rotate")) token=service.rotateTableToken("E","A",t.tableNo(),"actor",
                        new RotateTableTokenReq(EXPIRY,0L),"initial");
                if(action.equals("end")) session=service.startSession("E","A",null,
                        new StartDiningSessionReq(token.token(),null),"initial-session");
                int audits=f.sql().queryForObject("SELECT COUNT(*) FROM fnb_operation_receipt",Integer.class);
                long version=f.sql().queryForObject("SELECT version FROM fnb_table",Long.class);
                var finalToken=token;var finalSession=session;
                c.getBean(StorePolicyPublicationTest.Signals.class).afterFlush.set(true);
                assertThatThrownBy(() -> {
                    switch(action) {
                        case "rotate" -> service.rotateTableToken("E","A",t.tableNo(),"actor",
                                new RotateTableTokenReq(EXPIRY,0L),"fail");
                        case "start" -> service.startSession("E","A",null,new StartDiningSessionReq(finalToken.token(),null),"fail");
                        case "revoke" -> service.revokeTableToken("E","A",t.tableNo(),"actor",new RevokeTableTokenReq(1L,"撤销"),"fail");
                        default -> service.endSession(finalSession.sessionNo(),finalSession.accessToken(),null,"fail");
                    }
                }).isInstanceOf(IllegalStateException.class).hasMessage("after-session-audit-flush");
                assertThat(f.sql().queryForObject("SELECT version FROM fnb_table",Long.class)).isEqualTo(version);
                for(String table:List.of("sys_idempotent","fnb_operation_receipt"))
                    assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM "+table,Integer.class)).isEqualTo(audits);
                assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_table_token WHERE revoked_at IS NOT NULL",Integer.class)).isZero();
                assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_guest_session WHERE revoked_at IS NOT NULL",Integer.class)).isZero();
                if(action.equals("start")) assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_guest_session",Integer.class)).isZero();
            });
        }
    }
    @Test @EnabledIfEnvironmentVariable(named="FOOD_TEST_DISPOSABLE",matches="true")
    void sameVersionRotationHasOneWinner() {
        run(c -> {
            var f=fixture(c);var t=table(c);var service=c.getBean(DiningSessionService.class);
            var result=race(() -> service.rotateTableToken("E","A",t.tableNo(),"actor",new RotateTableTokenReq(EXPIRY,0L),"left"),
                    () -> service.rotateTableToken("E","A",t.tableNo(),"actor",new RotateTableTokenReq(EXPIRY,0L),"right"));
            assertThat(result).filteredOn(TableTokenVO.class::isInstance).hasSize(1);
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_table_token WHERE revoked_at IS NULL",Integer.class)).isOne();
        });
    }
    @Test @EnabledIfEnvironmentVariable(named="FOOD_TEST_DISPOSABLE",matches="true")
    void revocationRacingBootstrapNeverLeavesUsableOldSession() {
        run(c -> {
            var f=fixture(c);var t=table(c);var service=c.getBean(DiningSessionService.class);
            var token=service.rotateTableToken("E","A",t.tableNo(),"actor",new RotateTableTokenReq(EXPIRY,0L),"initial");
            race(() -> service.startSession("E","A",null,new StartDiningSessionReq(token.token(),null),"start"),
                    () -> service.revokeTableToken("E","A",t.tableNo(),"actor",new RevokeTableTokenReq(1L,"撤销"),"revoke"));
            assertThat(f.sql().queryForObject("SELECT COUNT(*) FROM fnb_guest_session WHERE revoked_at IS NULL",Integer.class)).isZero();
            code(() -> service.resolveTableToken(token.token()),ErrorCode.FOOD_TABLE_CODE_INVALID);
        });
    }
    List<Object> race(Callable<?> a,Callable<?> b) throws Exception {
        var barrier=new CyclicBarrier(2);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var x=pool.submit(() -> attempt(a,barrier));var y=pool.submit(() -> attempt(b,barrier));
            return List.of(x.get(30,TimeUnit.SECONDS),y.get(30,TimeUnit.SECONDS));
        }
    }
    Object attempt(Callable<?> call,CyclicBarrier barrier) throws Exception {
        barrier.await(10,TimeUnit.SECONDS);
        try { return call.call(); } catch(BizException e) {
            assertThat(e.errorCode()).isIn(ErrorCode.CONFLICT,ErrorCode.FOOD_TABLE_CODE_INVALID);return e.errorCode();
        }
    }
    @Test void authenticatedCustomerScopeStillUsesCredentialAuthorityAndRestoresSqlContext() {
        run(c -> {
            fixture(c);var t=table(c);var service=c.getBean(DiningSessionService.class);
            var token=service.rotateTableToken("E","A",t.tableNo(),"actor",new RotateTableTokenReq(EXPIRY,0L),"rotate");
            var scope=DataScopeSpec.of(ScopeDim.SELF,Set.of("buyer"));
            DataScopeContext.set(scope);
            try {
                assertThat(service.resolveTableToken(token.token()).storeNo()).isEqualTo("A");
                var session=service.startSession("E","A","buyer",new StartDiningSessionReq(token.token(),null),"start");
                code(() -> service.endSession(session.sessionNo(),session.accessToken(),"other","bad"),ErrorCode.NOT_FOUND);
                service.endSession(session.sessionNo(),session.accessToken(),"buyer","end");
                assertThat(DataScopeContext.current()).isSameAs(scope);
                assertThat(DataScopeContext.isSkipped()).isFalse();
            } finally { DataScopeContext.clear(); }
        });
    }
    @Test void expiredOrRevokedSessionCannotExecuteNewCommands() {
        run(c -> {
            var f=fixture(c);var t=table(c);var service=c.getBean(DiningSessionService.class);
            var token=service.rotateTableToken("E","A",t.tableNo(),"actor",new RotateTableTokenReq(EXPIRY,0L),"rotate");
            var session=service.startSession("E","A",null,new StartDiningSessionReq(token.token(),null),"start");
            f.sql().update("UPDATE fnb_guest_session SET expires_at='2000-01-01 00:00:00'");
            code(() -> service.endSession(session.sessionNo(),session.accessToken(),null,"expired"),ErrorCode.NOT_FOUND);
            f.sql().update("UPDATE fnb_guest_session SET expires_at='2099-01-01 00:00:00',revoked_at=CURRENT_TIMESTAMP");
            code(() -> service.endSession(session.sessionNo(),session.accessToken(),null,"revoked"),ErrorCode.NOT_FOUND);
        });
    }
    @Test void anonymousBearerCanEndItsOwnSessionAfterPlatformLoginWithoutClaimingOwnership() {
        run(c -> {
            var f=fixture(c);var table=table(c);var service=c.getBean(DiningSessionService.class);
            var token=service.rotateTableToken("E","A",table.tableNo(),"actor",new RotateTableTokenReq(EXPIRY,0L),"rotate");
            var session=service.startSession("E","A",null,new StartDiningSessionReq(token.token(),null),"anonymous");
            assertThat(service.endSession(session.sessionNo(),session.accessToken(),"logged-buyer","end").operation().status())
                    .isEqualTo("SUCCEEDED");
            assertThat(f.sql().queryForObject("SELECT buyer_no FROM fnb_guest_session",String.class)).isNull();
        });
    }
    /** 有操作就续：剩余不足 20 分钟才写库，顺延到 30 分钟后；从入桌起 4 小时与桌码到期封顶；死了的续不活。 */
    @Test void activeScanSessionIsExtendedWithinItsLimits() {
        run(c -> {
            var f=fixture(c);var t=table(c);var service=c.getBean(DiningSessionService.class);
            var token=service.rotateTableToken("E","A",t.tableNo(),"actor",
                    new RotateTableTokenReq(Instant.now().plus(9,ChronoUnit.HOURS),0L),"rotate");
            service.startSession("E","A",null,new StartDiningSessionReq(token.token(),null),"start");
            var sessions=c.getBean(GuestSessionMapper.class);
            var start=Instant.now().truncatedTo(ChronoUnit.MILLIS);
            // 固定出「入桌时刻」与「到期」，再用不同时钟去续
            f.sql().update("UPDATE fnb_guest_session SET created_at=?,expires_at=?",
                    LocalDateTime.ofInstant(start,ZoneId.systemDefault()),utc(start.plus(30,ChronoUnit.MINUTES)));
            renew(c,sessions,start.plus(10,ChronoUnit.MINUTES));
            assertThat(expiry(f)).isEqualTo(utc(start.plus(30,ChronoUnit.MINUTES)));
            renew(c,sessions,start.plus(11,ChronoUnit.MINUTES));
            assertThat(expiry(f)).isEqualTo(utc(start.plus(41,ChronoUnit.MINUTES)));
            assertThat(f.sql().queryForObject("SELECT version FROM fnb_guest_session",Long.class)).isZero();
            // 4 小时封顶
            f.sql().update("UPDATE fnb_guest_session SET expires_at=?",utc(start.plus(235,ChronoUnit.MINUTES)));
            renew(c,sessions,start.plus(230,ChronoUnit.MINUTES));
            assertThat(expiry(f)).isEqualTo(utc(start.plus(4,ChronoUnit.HOURS)));
            // 桌码到期封顶
            f.sql().update("UPDATE fnb_guest_session SET expires_at=?",utc(start.plus(15,ChronoUnit.MINUTES)));
            f.sql().update("UPDATE fnb_table_token SET expires_at=?",utc(start.plus(20,ChronoUnit.MINUTES)));
            renew(c,sessions,start.plus(5,ChronoUnit.MINUTES));
            assertThat(expiry(f)).isEqualTo(utc(start.plus(20,ChronoUnit.MINUTES)));
            // 过期、撤销、读到之后才被撤销的，都不动
            var before=expiry(f);
            renew(c,sessions,start.plus(21,ChronoUnit.MINUTES));
            f.sql().update("UPDATE fnb_table_token SET expires_at=?",utc(start.plus(3,ChronoUnit.HOURS)));
            var held=sessions.selectOne(null);
            f.sql().update("UPDATE fnb_guest_session SET revoked_at=CURRENT_TIMESTAMP");
            renewal(c,sessions,start.plus(10,ChronoUnit.MINUTES)).renew(held);
            assertThat(expiry(f)).isEqualTo(before);
        });
    }
    @Test void startTellsTheGuestWhichStoreAndTableTheyAreAt() {
        run(c -> {
            var f=fixture(c);var t=table(c);var service=c.getBean(DiningSessionService.class);
            var token=service.rotateTableToken("E","A",t.tableNo(),"actor",new RotateTableTokenReq(EXPIRY,0L),"rotate");
            var named=service.startSession("E","A",null,new StartDiningSessionReq(token.token(),null),"named");
            assertThat(named.storeNo()).isEqualTo("A");
            assertThat(named.tableNo()).isEqualTo(t.tableNo());
            assertThat(named.tableLabel()).isEqualTo("四人桌");
            f.sql().update("UPDATE fnb_table SET name=NULL");
            assertThat(service.startSession("E","A",null,new StartDiningSessionReq(token.token(),null),"plain")
                    .tableLabel()).isEqualTo("T1");
        });
    }
    private static LocalDateTime utc(Instant at) { return LocalDateTime.ofInstant(at,ZoneOffset.UTC); }
    private static LocalDateTime expiry(Fixture f) {
        return f.sql().queryForObject("SELECT expires_at FROM fnb_guest_session",LocalDateTime.class);
    }
    private static GuestSessionRenewal renewal(AssertableApplicationContext c,GuestSessionMapper sessions,Instant at) {
        return new GuestSessionRenewal(sessions,c.getBean(TableTokenMapper.class),Clock.fixed(at,ZoneOffset.UTC));
    }
    private static void renew(AssertableApplicationContext c,GuestSessionMapper sessions,Instant at) {
        renewal(c,sessions,at).renew(sessions.selectOne(null));
    }
    static void code(Runnable r,ErrorCode expected) {
        assertThatThrownBy(r::run).isInstanceOfSatisfying(BizException.class,e -> assertThat(e.errorCode()).isEqualTo(expected));
    }
    @Configuration(proxyBeanMethods=false)
    static class Sessions {
        @Bean
        FoodDataScopeRegistration foodScopes() {
            return new FoodDataScopeRegistration();
        }
        @Bean
        MapperFactoryBean<TableTokenMapper> tokens(
                @Qualifier("foodSqlSessionTemplate") SqlSessionTemplate t) {
            var m=new MapperFactoryBean<>(TableTokenMapper.class);
            m.setSqlSessionTemplate(t); return m;
        }
        @Bean
        MapperFactoryBean<GuestSessionMapper> guests(
                @Qualifier("foodSqlSessionTemplate") SqlSessionTemplate t) {
            var m=new MapperFactoryBean<>(GuestSessionMapper.class);
            m.setSqlSessionTemplate(t); return m;
        }
        @Bean
        DiningSessionService sessions(TableAreaMapper areas,
                TableMapper tables,
                TableTokenMapper tokens,
                GuestSessionMapper guests,
                OperationReceiptMapper actions,
                RequestIdempotencyPort idem,
                PlatformTransactionManager manager,
                StorePolicyPublicationTest.Signals signals) {
            OperationReceiptMapper checked=FoodAuditFault.afterInsert(actions,() -> {
                if(signals.afterFlush.get()) TransactionSynchronizationManager
                        .registerSynchronization(new TransactionSynchronization() {
                            @Override public void beforeCommit(boolean readOnly) {
                                throw new IllegalStateException("after-session-audit-flush");
                            }
                        });
            });
            return new DiningSessionServiceImpl(areas,tables,tokens,guests,checked,idem,manager);
        }
    }
}
