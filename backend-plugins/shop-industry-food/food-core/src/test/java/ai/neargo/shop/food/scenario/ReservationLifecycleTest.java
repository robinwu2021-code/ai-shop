package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.spi.user.StoreCardQueryPort;
import ai.neargo.shop.spi.user.StoreDirectoryPort.StoreCard;
import java.util.Map;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.CheckResultVO;
import ai.neargo.shop.food.dto.CheckVO;
import ai.neargo.shop.food.dto.OpenCheckReq;
import ai.neargo.shop.food.dto.ReservationContracts.ArriveReq;
import ai.neargo.shop.food.dto.ReservationContracts.ChangeReq;
import ai.neargo.shop.food.dto.ReservationContracts.CreateReq;
import ai.neargo.shop.food.dto.ReservationContracts.DetailVO;
import ai.neargo.shop.food.dto.ReservationContracts.TransitionReq;
import ai.neargo.shop.food.dto.StoreOperationPolicyResultVO;
import ai.neargo.shop.food.dto.TableVersionReq;
import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.entity.FnbReservation;
import ai.neargo.shop.food.entity.FnbReservationTable;
import ai.neargo.shop.food.entity.FnbTable;
import ai.neargo.shop.food.entity.FnbTableArea;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReservationMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableAreaMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOccupancyMapper;
import ai.neargo.shop.food.mapper.ReservationTableMapper;
import ai.neargo.shop.food.service.CheckService;
import ai.neargo.shop.food.service.StoreOperationService;
import ai.neargo.shop.food.service.impl.ReservationServiceImpl;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import ai.neargo.shop.food.service.support.ReservationPreorderLifecycle;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.ObjectMapper;

/** Lifecycle policy tests use the actual lock/validation service; database race tests remain separate. */
class ReservationLifecycleTest {
    final ReservationMapper rows=mock(ReservationMapper.class);
    final ReservationTableMapper memberships=mock(ReservationTableMapper.class);
    final TableAreaMapper areas=mock(TableAreaMapper.class);
    final TableMapper tables=mock(TableMapper.class);
    final TableOccupancyMapper occupancies=mock(TableOccupancyMapper.class);
    final OperationReceiptMapper actions=mock(OperationReceiptMapper.class);
    final CheckService checks=mock(CheckService.class);
    final StoreOperationService policies=mock(StoreOperationService.class);
    final RequestIdempotencyPort idem=mock(RequestIdempotencyPort.class);
    final PlatformTransactionManager manager=mock(PlatformTransactionManager.class);
    final AtomicReference<FnbReservation> saved=new AtomicReference<>();
    final ReservationServiceImpl service;
    final StoreCardQueryPort stores=mock(StoreCardQueryPort.class);

    ReservationLifecycleTest() {
        var card=mock(StoreCard.class); when(card.entityNo()).thenReturn("E"); when(card.active()).thenReturn(true);
        when(stores.cards(List.of("S"))).thenReturn(Map.of("S",card));
        when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(idem.execute(anyString(),anyString(),anyString(),anyString(),eq(DetailVO.class),any()))
                .thenAnswer(call -> ((Supplier<?>)call.getArgument(5)).get());
        when(rows.selectList(any())).thenAnswer(call -> saved.get()==null?List.of():List.of(saved.get()));
        doAnswer(call -> { saved.set(call.getArgument(0)); return 1; }).when(rows).insert(any(FnbReservation.class));
        when(rows.updateById(any(FnbReservation.class))).thenAnswer(call -> {
            FnbReservation row=call.getArgument(0); row.setVersion(row.getVersion()+1); return 1;
        });
        var area=new FnbTableArea(); area.setAreaNo("A"); area.setStatus("ACTIVE");
        when(areas.selectList(any())).thenReturn(List.of(area));
        var table=new FnbTable(); table.setTableNo("T"); table.setAreaNo("A"); table.setStatus("ACTIVE");
        table.setCapacity(4); table.setVersion(3L); table.setTurnoverState("IDLE");
        when(tables.selectList(any())).thenReturn(List.of(table));
        when(occupancies.selectCount(any())).thenReturn(0L);
        when(memberships.selectList(any())).thenAnswer(call -> {
            if(saved.get()==null) return List.of();
            var row=new FnbReservationTable(); row.setTableNo("T"); return List.of(row);
        });
        service=new ReservationServiceImpl(rows,memberships,areas,tables,occupancies,actions,checks,policies,idem,
                new ObjectMapper(),stores,manager,manager,Clock.systemUTC());
    }
    CreateReq request() {
        Instant start=Instant.now().plusSeconds(600).truncatedTo(ChronoUnit.MILLIS);
        return new CreateReq(2,start,start.plusSeconds(3600),"encrypted-contact-ref",List.of(new TableVersionReq("T",3L)));
    }
    void create() { service.create("E","S","staff",request(),"create-key"); }
    void code(Runnable action,ErrorCode expected) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BizException.class,
                failure -> assertThat(failure.errorCode()).isEqualTo(expected));
    }
    @Test void realOverlapRejectsBeforeCreatingReservation() {
        when(memberships.overlaps(eq("E"),eq("S"),eq("T"),any(),any(),isNull())).thenReturn(1L);
        code(this::create,ErrorCode.CONFLICT);
        verify(rows,never()).insert(any(FnbReservation.class));
    }
    @Test void openOccupancyNeverInventsFutureDeparture() {
        when(occupancies.selectCount(any())).thenReturn(1L);
        code(this::create,ErrorCode.CONFLICT);
        verify(rows,never()).insert(any(FnbReservation.class));
    }
    ReservationServiceImpl at(Instant now) {
        return new ReservationServiceImpl(rows,memberships,areas,tables,occupancies,actions,checks,policies,idem,
                new ObjectMapper(),stores,manager,manager,Clock.fixed(now,ZoneOffset.UTC));
    }
    static CreateReq from(Instant start) {
        return new CreateReq(2,start,start.plusSeconds(3600),"guest",List.of(new TableVersionReq("T",3L)));
    }
    static void refused(Runnable action,String reason) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BizDetailedException.class, failure -> {
            assertThat(failure.errorCode()).isEqualTo(ErrorCode.CONFLICT);
            assertThat(failure.details()).isEqualTo(Map.of("reason",reason));
        });
    }
    /** 桌上有客人：只挡从现在起 3 小时内开始的；整 3 小时、更晚、隔天、跨午夜都照这个差算 */
    @Test void seatedTableOnlyRefusesReservationsStartingWithinThreeHours() {
        when(occupancies.selectCount(any())).thenReturn(1L);
        for(var now:List.of(Instant.parse("2026-12-26T04:00:00Z"),Instant.parse("2026-12-26T22:30:00Z"),
                Instant.parse("2026-12-26T15:59:59.500Z"))) {
            var service=at(now);
            for(var soon:List.of(Duration.ofMinutes(1),Duration.ofHours(2),Duration.ofHours(3).minusMillis(1))) {
                saved.set(null);
                refused(() -> service.create("E","S","staff",from(now.plus(soon)),"soon"),"TABLE_IN_USE");
                assertThat(saved.get()).isNull();
            }
            for(var later:List.of(Duration.ofHours(3),Duration.ofHours(5),Duration.ofDays(1))) {
                saved.set(null);
                assertThat(service.create("E","S","staff",from(now.plus(later)),"later").reservation().status())
                        .isEqualTo("CONFIRMED");
            }
        }
    }
    /** 改期照同一条规则；时间、桌都没动的（只改备注、人数）不再问桌上有没有人，也不被自己那笔挡 */
    @Test void changingFollowsTheSameRuleButNeverRefusesWhatTheReservationAlreadyHolds() {
        var now=Instant.parse("2026-12-26T04:00:00Z"); var evening=now.plus(Duration.ofHours(6));
        when(occupancies.selectCount(any())).thenReturn(1L);
        at(now).create("E","S","staff",from(evening),"create-key"); String number=saved.get().getReservationNo();
        refused(() -> at(now).change("E","S","staff",number,new ChangeReq(0L,from(now.plus(Duration.ofHours(2))),"提前"),"early"),
                "TABLE_IN_USE");
        assertThat(saved.get().getStartAt().toInstant(ZoneOffset.UTC)).isEqualTo(evening);
        at(now).change("E","S","staff",number,new ChangeReq(0L,from(now.plus(Duration.ofHours(4))),"提前一点"),"moved");
        var close=now.plus(Duration.ofHours(3));
        var kept=from(now.plus(Duration.ofHours(4)));
        at(close).change("E","S","staff",number,new ChangeReq(1L,
                new CreateReq(4,kept.startAt(),kept.endAt(),"guest",kept.tables()),"多两人"),"party");
        assertThat(saved.get().getPartySize()).isEqualTo(4);
        verify(memberships,times(2)).overlaps("E","S","T",saved.get().getStartAt(),saved.get().getEndAt(),number);
    }
    /** 过了预约时间桌子还没空：时间不动就还能换桌；时段已经结束、或改到另一个过去的时间不行 */
    @Test void aLateReservationCanStillChangeTableUntilItEnds() {
        var now=Instant.parse("2026-12-26T04:00:00Z"); var start=now.plus(Duration.ofMinutes(10));
        at(now).create("E","S","staff",from(start),"create-key"); String number=saved.get().getReservationNo();
        var late=start.plus(Duration.ofMinutes(20));
        code(() -> at(late).change("E","S","staff",number,new ChangeReq(0L,from(start.plusSeconds(60)),"x"),"past"),
                ErrorCode.BAD_REQUEST);
        code(() -> at(start.plusSeconds(3600)).change("E","S","staff",number,new ChangeReq(0L,from(start),"x"),"over"),
                ErrorCode.BAD_REQUEST);
        assertThat(at(late).change("E","S","staff",number,new ChangeReq(0L,from(start),"换桌"),"table")
                .reservation().version()).isEqualTo(1L);
    }
    @Test void everyRefusalSaysWhy() {
        when(memberships.overlaps(any(),any(),any(),any(),any(),isNull())).thenReturn(1L);
        refused(this::create,"TABLE_RESERVED");
        var asked=request();
        when(memberships.overlaps(any(),any(),any(),any(),any(),isNull())).thenReturn(0L);
        refused(() -> service.create("E","S","staff",new CreateReq(9,asked.startAt(),asked.endAt(),"guest",asked.tables()),
                "big"),"TABLE_TOO_SMALL");
        refused(() -> service.create("E","S","staff",new CreateReq(2,asked.startAt(),asked.endAt(),"guest",
                List.of(new TableVersionReq("T",2L))),"stale"),"TABLE_CHANGED");
    }
    @Test void changedCreateKeyPayloadRemainsRejectedAfterIdempotencyRetention() {
        var request=request(); service.create("E","S","staff",request,"create-key");
        var changed=new CreateReq(3,request.startAt(),request.endAt(),request.contactRef(),request.tables());
        code(() -> service.create("E","S","staff",changed,"create-key"),ErrorCode.CONFLICT);
    }
    @Test void staleCancelAndEarlyNoShowDoNotReleaseAllocation() {
        create(); String number=saved.get().getReservationNo();
        code(() -> service.cancel("E","S","staff",number,new TransitionReq(9L,"cancel"),"cancel"),ErrorCode.CONFLICT);
        code(() -> service.noShow("E","S","staff",number,new TransitionReq(0L,"missing"),"missing"),ErrorCode.CONFLICT);
        assertThat(saved.get().getStatus()).isEqualTo("CONFIRMED");
    }
    /** 过预约时间 15 分钟才能标未到；时段更短的，结束就能标 */
    @Test void noShowOpensFifteenMinutesAfterTheAppointedTime() {
        create(); var row=saved.get(); var missing=new TransitionReq(0L,"missing");
        var now=LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MILLIS);
        row.setStartAt(now.minusMinutes(15).plusSeconds(20)); row.setEndAt(now.plusHours(2));
        assertThat(service.get("E","S",row.getReservationNo()).reservation().noShowFrom())
                .isEqualTo(row.getStartAt().plusMinutes(15).toInstant(ZoneOffset.UTC));
        code(() -> service.noShow("E","S","staff",row.getReservationNo(),missing,"early"),ErrorCode.CONFLICT);
        row.setStartAt(now.minusMinutes(5)); row.setEndAt(now.plusSeconds(20));
        assertThat(service.get("E","S",row.getReservationNo()).reservation().noShowFrom())
                .isEqualTo(row.getEndAt().toInstant(ZoneOffset.UTC));
        code(() -> service.noShow("E","S","staff",row.getReservationNo(),missing,"short"),ErrorCode.CONFLICT);
        row.setStartAt(now.minusMinutes(15)); row.setEndAt(now.plusHours(2));
        assertThat(service.noShow("E","S","staff",row.getReservationNo(),missing,"late").reservation().status())
                .isEqualTo("NO_SHOW");
    }

    /** 姓名、电话、备注只有查询回；写接口的回应会存进防重记录，不能带。改期没带的不抹掉，空字符串才清 */
    @Test void contactIsReturnedByReadsOnlyAndSurvivesAnOldAppsChange() {
        var asked=request(); var tables=asked.tables();
        var created=service.create("E","S","staff",new CreateReq(2,asked.startAt(),asked.endAt()," 王小明 ",tables,
                "02-2345 6789#12"," 对花生过敏，要儿童椅 "),"create-key").reservation();
        assertThat(created.note()).isNull(); assertThat(created.contactRef()).isNull(); assertThat(created.contactPhone()).isNull();
        String number=created.reservationNo();
        var read=service.get("E","S",number).reservation();
        assertThat(read.contactRef()).isEqualTo("王小明"); assertThat(read.contactPhone()).isEqualTo("02-2345 6789#12");
        assertThat(read.note()).isEqualTo("对花生过敏，要儿童椅");
        var changed=service.change("E","S","staff",number,new ai.neargo.shop.food.dto.ReservationContracts.ChangeReq(0L,
                new CreateReq(3,asked.startAt(),asked.endAt(),"王小明",tables),"多一人"),"change-1").reservation();
        assertThat(changed.contactRef()).isNull(); assertThat(changed.contactPhone()).isNull();
        var kept=service.get("E","S",number).reservation();
        assertThat(kept.contactPhone()).isEqualTo("02-2345 6789#12"); assertThat(kept.note()).isEqualTo("对花生过敏，要儿童椅");
        service.change("E","S","staff",number,new ai.neargo.shop.food.dto.ReservationContracts.ChangeReq(1L,
                new CreateReq(3,asked.startAt(),asked.endAt(),"王小明",tables,"","  "),"都不留"),"change-2");
        var cleared=service.get("E","S",number).reservation();
        assertThat(cleared.contactPhone()).isNull(); assertThat(cleared.note()).isNull();
    }

    /** 不带电话、备注的请求，摘要的内容与加这一项之前一样：换包前后同一个请求键重送仍认得 */
    @Test void aRequestWithoutAPhoneSerializesAsBefore() {
        var at=Instant.parse("2026-12-26T10:00:00Z");
        assertThat(new ObjectMapper().writeValueAsString(new CreateReq(2,at,at.plusSeconds(60),"A",
                List.of(new TableVersionReq("T",3L))))).doesNotContain("contactPhone","note");
    }

    @Test void cancellationEndsLocalHoldThroughOwnerStateAndEmitsAudit() {
        create(); var row=saved.get();
        var result=service.cancel("E","S","staff",row.getReservationNo(),new TransitionReq(0L,"guest cancelled"),"cancel");
        assertThat(result.reservation().status()).isEqualTo("CANCELLED");
        assertThat(result.reservation().version()).isEqualTo(1L);
        verify(actions,times(2)).insert(any(FnbOperationReceipt.class));
    }
    @Test void paidOrExternallyHeldLegacyReservationsCannotBeMutated() {
        create(); saved.get().setResourceHoldNo("shared-authority");
        code(() -> service.cancel("E","S","staff",saved.get().getReservationNo(),
                new TransitionReq(0L,"cancel"),"cancel"),ErrorCode.FORBIDDEN);
    }
    @Test void arrivalCarriesAuthoritativePostpayPolicyAndOriginalBoundToCheckOwner() {
        create(); var row=saved.get();
        var at=LocalDateTime.ofInstant(Instant.now().truncatedTo(ChronoUnit.MILLIS),ZoneOffset.UTC);
        row.setStartAt(at.minusMinutes(10)); row.setEndAt(at.plusMinutes(30));
        when(policies.getPolicy(eq("E"),eq("S"),any()))
                .thenReturn(new StoreOperationPolicyResultVO("POL","UTC",0,"POSTPAY",List.of(),0));
        when(checks.openReservedCheck(eq("E"),eq("S"),eq("staff"),any(),anyString(),any())).thenAnswer(call -> {
            OpenCheckReq request=call.getArgument(3);
            assertThat(request.payMode()).isEqualTo("POSTPAY");
            assertThat((Instant)call.getArgument(5)).isEqualTo(row.getEndAt().toInstant(ZoneOffset.UTC));
            assertThat(row.getStatus()).isEqualTo("ARRIVED");
            return new CheckResultVO(new CheckVO("CHECK","S",at.toLocalDate(),"OPEN","POSTPAY",2,List.of("T"),0));
        });
        var result=service.arrive("E","S","staff",row.getReservationNo(),
                new ArriveReq(0L,List.of(new TableVersionReq("T",3L))),"arrive");
        assertThat(result.reservation().checkNo()).isEqualTo("CHECK");
        verify(memberships).overlaps("E","S","T",row.getStartAt(),row.getEndAt(),row.getReservationNo());
    }

    /** 客人早到：订位开始前 1 小时内可以标到店，再早不行 */
    @Test void guestsMayArriveUpToAnHourEarly() {
        create(); var row=saved.get();
        var at=LocalDateTime.ofInstant(Instant.now().truncatedTo(ChronoUnit.MILLIS),ZoneOffset.UTC);
        var arrive=new ArriveReq(0L,List.of(new TableVersionReq("T",3L)));
        when(policies.getPolicy(eq("E"),eq("S"),any()))
                .thenReturn(new StoreOperationPolicyResultVO("POL","UTC",0,"POSTPAY",List.of(),0));
        when(checks.openReservedCheck(eq("E"),eq("S"),eq("staff"),any(),anyString(),any()))
                .thenReturn(new CheckResultVO(new CheckVO("CHECK","S",at.toLocalDate(),"OPEN","POSTPAY",2,List.of("T"),0)));
        row.setStartAt(at.plusMinutes(61)); row.setEndAt(at.plusMinutes(120));
        code(() -> service.arrive("E","S","staff",row.getReservationNo(),arrive,"too-early"),ErrorCode.CONFLICT);
        assertThat(row.getStatus()).isNotEqualTo("ARRIVED");
        row.setStartAt(at.plusMinutes(60));
        assertThat(service.arrive("E","S","staff",row.getReservationNo(),arrive,"early").reservation().checkNo())
                .isEqualTo("CHECK");
    }

    // ---- 跨库：订位在行业库，预点单与服务单在交易库（ADR-068 修订二、TDD-餐饮域迁移新库 §2.7）----
    final DataSource industryDb=h2("industry");
    final DataSource tradeDb=h2("trade");
    final ReservationPreorderLifecycle preorders=mock(ReservationPreorderLifecycle.class);
    final ReservationServiceImpl split=new ReservationServiceImpl(rows,memberships,areas,tables,occupancies,actions,
            checks,policies,idem,new ObjectMapper(),stores,new DataSourceTransactionManager(industryDb),
            new DataSourceTransactionManager(tradeDb),Clock.systemUTC());
    { split.setPreorderLifecycle(preorders); }
    static DataSource h2(String name) {
        return new DriverManagerDataSource("jdbc:h2:mem:"+name+"_"+UUID.randomUUID()+";DB_CLOSE_DELAY=-1","sa","");
    }

    @Test void cancellationCleansPreordersInTradeTransactionAndWritesReservationInIndustryTransaction() {
        split.create("E","S","staff",request(),"create-key");
        var inTrade=new AtomicBoolean(); var statusInIndustry=new AtomicBoolean();
        doAnswer(call -> { inTrade.set(TransactionSynchronizationManager.hasResource(tradeDb)); return null; })
                .when(preorders).cancelled(any(),any(),any(),any(),any());
        when(rows.updateById(any(FnbReservation.class))).thenAnswer(call -> {
            statusInIndustry.set(TransactionSynchronizationManager.hasResource(industryDb));
            FnbReservation row=call.getArgument(0); row.setVersion(row.getVersion()+1); return 1;
        });
        var result=split.cancel("E","S","staff",saved.get().getReservationNo(),new TransitionReq(0L,"guest"),"cancel");
        assertThat(result.reservation().status()).isEqualTo("CANCELLED");
        assertThat(inTrade).as("预点单清理要在交易事务里（ReservationPreorderLifecycle 是 MANDATORY）").isTrue();
        assertThat(statusInIndustry).as("订位状态写在行业事务里，锁才有效").isTrue();
    }

    @Test void noShowRetryFinishesTradeCleanupAfterReservationAlreadyCommitted() {
        split.create("E","S","staff",request(),"create-key"); var row=saved.get();
        row.setEndAt(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1));
        // 上一次：行业库已标为未到（版本 0→1），交易侧清理与审计随交易事务回滚。
        row.setStatus("NO_SHOW"); row.setVersion(1L);
        when(actions.selectCount(any())).thenReturn(0L);
        var result=split.noShow("E","S","staff",row.getReservationNo(),new TransitionReq(0L,"missing"),"missing");
        assertThat(result.reservation().status()).isEqualTo("NO_SHOW");
        verify(preorders).cancelled("E","S",row.getReservationNo(),"staff","missing");
        // 已有审计（交易侧已提交过）就不是重放，按版本冲突拒绝。
        when(actions.selectCount(any())).thenReturn(1L);
        code(() -> split.noShow("E","S","staff",row.getReservationNo(),new TransitionReq(0L,"missing"),"again"),
                ErrorCode.CONFLICT);
    }

    /**
     * 标未到（或取消）时行业库已提交、交易侧（预点单清理、到店单取消、审计）回滚，店员又没重试：
     * 补做扫描替他做完交易侧，预点单与到店单取消后它们占的时段容量才会释放。已有审计（交易侧做过）的跳过。
     */
    @Test void transitionRecoveryFinishesTradeCleanupNobodyRetried() {
        split.create("E","S","staff",request(),"create-key"); var row=saved.get();
        row.setStatus("NO_SHOW"); row.setVersion(1L); row.setUpdatedBy("staff");
        row.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(10));
        when(actions.selectCount(any())).thenReturn(0L);
        assertThat(split.recoverTransitions(java.time.Duration.ofMinutes(5),10)).isEqualTo(1);
        verify(preorders).cancelled(eq("E"),eq("S"),eq(row.getReservationNo()),eq("SYSTEM"),anyString());
        verify(actions).insert(org.mockito.ArgumentMatchers.<FnbOperationReceipt>argThat(a -> "RESERVATION_NO_SHOW".equals(a.getAction())));
        when(actions.selectCount(any())).thenReturn(1L);
        assertThat(split.recoverTransitions(java.time.Duration.ofMinutes(5),10)).isZero();
    }

    @Test void arrivalAttachesCheckOnlyToALiveReservationAndMarksItArrived() {
        split.create("E","S","staff",request(),"create-key"); var row=saved.get();
        var at=LocalDateTime.ofInstant(Instant.now().truncatedTo(ChronoUnit.MILLIS),ZoneOffset.UTC);
        row.setStartAt(at.minusMinutes(10)); row.setEndAt(at.plusMinutes(30));
        when(policies.getPolicy(eq("E"),eq("S"),any()))
                .thenReturn(new StoreOperationPolicyResultVO("POL","UTC",0,"POSTPAY",List.of(),0));
        when(checks.openReservedCheck(eq("E"),eq("S"),eq("staff"),any(),anyString(),any()))
                .thenReturn(new CheckResultVO(new CheckVO("CHECK","S",at.toLocalDate(),"OPEN","POSTPAY",2,List.of("T"),0)));
        // 第 ① 步按回执重放（上次开台被拒、订位已退回 CONFIRMED）：第 ③ 步不能把帐单挂到 CONFIRMED 上。
        when(idem.execute(anyString(),eq(FoodCommandFingerprint.scope("RESERVATION_ARRIVE","E","S")),anyString(),anyString(),eq(DetailVO.class),any()))
                .thenAnswer(call -> split.get("E","S",row.getReservationNo()));
        var result=split.arrive("E","S","staff",row.getReservationNo(),
                new ArriveReq(0L,List.of(new TableVersionReq("T",3L))),"arrive");
        assertThat(result.reservation().status()).isEqualTo("ARRIVED");
        assertThat(result.reservation().checkNo()).isEqualTo("CHECK");
        row.setCheckNo(null); row.setStatus("CANCELLED");
        code(() -> split.arrive("E","S","staff",row.getReservationNo(),
                new ArriveReq(row.getVersion(),List.of(new TableVersionReq("T",3L))),"arrive"),ErrorCode.CONFLICT);
    }

    @Test void arrivalResumedByAnotherStaffOpensTheSameCheckAsTheFirstAttempt() {
        split.create("E","S","staff",request(),"create-key"); var row=saved.get();
        var at=LocalDateTime.ofInstant(Instant.now().truncatedTo(ChronoUnit.MILLIS),ZoneOffset.UTC);
        row.setStartAt(at.minusMinutes(10)); row.setEndAt(at.plusMinutes(30));
        // 上一次：店员 A 已标到店，开台结果不明（未挂帐单）。店员 B 用当前版本接着开台。
        row.setStatus("ARRIVED"); row.setUpdatedBy("staffA");
        when(policies.getPolicy(eq("E"),eq("S"),any()))
                .thenReturn(new StoreOperationPolicyResultVO("POL","UTC",0,"POSTPAY",List.of(),0));
        when(checks.openReservedCheck(eq("E"),eq("S"),anyString(),any(),anyString(),any()))
                .thenReturn(new CheckResultVO(new CheckVO("CHECK","S",at.toLocalDate(),"OPEN","POSTPAY",2,List.of("T"),0)));
        split.arrive("E","S","staffB",row.getReservationNo(),
                new ArriveReq(row.getVersion(),List.of(new TableVersionReq("T",3L))),"arrive-b");
        // 帐单号按开台人派生：必须沿用标到店的人，否则会另开一张、原帐单成了孤儿。
        verify(checks).openReservedCheck(eq("E"),eq("S"),eq("staffA"),any(),eq("RSV-"+row.getReservationNo()),any());
    }

    @Test void arrivalRecoveryAttachesTheReservedCheckOrRevertsToConfirmed() {
        split.create("E","S","staff",request(),"create-key"); var row=saved.get();
        row.setStatus("ARRIVED"); row.setUpdatedBy("staff");
        row.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(10));
        String reserved=ai.neargo.shop.food.service.support.CommandBusinessKey.derive(
                "FCHK","OPEN_RESERVED_CHECK","E","S","staff","RSV-"+row.getReservationNo());
        when(checks.getCheck("E","S",reserved)).thenReturn(new ai.neargo.shop.food.dto.CheckDetailVO(
                new CheckVO(reserved,"S",row.getStartAt().toLocalDate(),"OPEN","POSTPAY",2,List.of("T"),0),List.of(),List.of()));
        assertThat(split.recoverArrivals(java.time.Duration.ofMinutes(5),10)).isEqualTo(1);
        assertThat(row.getCheckNo()).isEqualTo(reserved);
        assertThat(row.getStatus()).isEqualTo("ARRIVED");

        // 开台没成（帐单不存在）：退回 CONFIRMED，店员可重新办到店。
        row.setCheckNo(null); row.setUpdatedBy("staff");
        row.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(10));
        when(checks.getCheck("E","S",reserved)).thenThrow(BizException.of(ErrorCode.NOT_FOUND));
        assertThat(split.recoverArrivals(java.time.Duration.ofMinutes(5),10)).isEqualTo(1);
        assertThat(row.getStatus()).isEqualTo("CONFIRMED");
        assertThat(row.getCheckNo()).isNull();
    }

    // ---- 没点过菜就取消开桌：预订回到待到店（清单第 118 项）----
    private void seatedOn(FnbReservation row,String check) {
        row.setStatus("ARRIVED"); row.setCheckNo(check); row.setUpdatedBy("staff");
        row.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(10));
    }
    /** 操作记录真的留下来，退回过的查得到 */
    private void rememberActions() {
        var receipts=new java.util.ArrayList<FnbOperationReceipt>();
        doAnswer(call -> { receipts.addFirst(call.getArgument(0)); return 1; }).when(actions).insert(any(FnbOperationReceipt.class));
        when(actions.selectList(any())).thenAnswer(call -> receipts.stream()
                .filter(a -> "RESERVATION_UNSEATED".equals(a.getAction())).limit(1).toList());
    }
    @Test void unseatingGivesTheReservationBackOnceAndOnlyForItsOwnCheck() {
        split.create("E","S","staff",request(),"create-key"); var row=saved.get(); rememberActions();
        seatedOn(row,"CHECK");
        assertThat(split.unseat("E","OTHER","CHECK","staff")).isFalse();
        assertThat(split.unseat("E","S","ANOTHER","staff")).isFalse();
        assertThat(split.unseat("E","S","CHECK","staff")).isTrue();
        assertThat(row.getStatus()).isEqualTo("CONFIRMED"); assertThat(row.getCheckNo()).isNull();
        assertThat(split.unseat("E","S","CHECK","staff")).isFalse();
        verify(preorders,times(1)).unseated("E","S",row.getReservationNo(),"staff");
    }
    /** 退回过的，开台换一把请求键；中断后后台按同一把去找那张帐单 */
    @Test void seatingAgainUsesANewKeyThatTheRecoveryAlsoKnows() {
        split.create("E","S","staff",request(),"create-key"); var row=saved.get(); rememberActions();
        seatedOn(row,"CHECK"); split.unseat("E","S","CHECK","staff");
        String key="RSV-"+row.getReservationNo()+"-"+row.getVersion();
        when(policies.getPolicy(eq("E"),eq("S"),any()))
                .thenReturn(new StoreOperationPolicyResultVO("POL","UTC",0,"POSTPAY",List.of(),0));
        when(checks.openReservedCheck(any(),any(),any(),any(),any(),any())).thenThrow(new IllegalStateException("answer lost"));
        assertThatThrownBy(() -> split.arrive("E","S","staff",row.getReservationNo(),
                new ArriveReq(row.getVersion(),List.of(new TableVersionReq("T",3L))),"again")).hasMessage("answer lost");
        verify(checks).openReservedCheck(eq("E"),eq("S"),eq("staff"),any(),eq(key),any());
        row.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(10));
        String reserved=ai.neargo.shop.food.service.support.CommandBusinessKey.derive(
                "FCHK","OPEN_RESERVED_CHECK","E","S","staff",key);
        when(checks.getCheck("E","S",reserved)).thenReturn(new ai.neargo.shop.food.dto.CheckDetailVO(
                new CheckVO(reserved,"S",row.getStartAt().toLocalDate(),"OPEN","POSTPAY",2,List.of("T"),0),List.of(),List.of()));
        assertThat(split.recoverArrivals(Duration.ofMinutes(5),10)).isEqualTo(1);
        assertThat(row.getCheckNo()).isEqualTo(reserved);
    }
    /** 桌位订给别人、拿光了的，仍能取消；本来就没有桌位的旧资料照旧不能动 */
    @Test void aReservationLeftWithoutTablesCanStillBeCancelled() {
        split.create("E","S","staff",request(),"create-key"); var row=saved.get(); rememberActions();
        when(memberships.selectList(any())).thenReturn(List.of());
        code(() -> split.cancel("E","S","staff",row.getReservationNo(),new TransitionReq(0L,"x"),"legacy"),ErrorCode.FORBIDDEN);
        seatedOn(row,"CHECK"); split.unseat("E","S","CHECK","staff");
        assertThat(split.cancel("E","S","staff",row.getReservationNo(),new TransitionReq(row.getVersion(),"x"),"cancel")
                .reservation().status()).isEqualTo("CANCELLED");
    }
}
