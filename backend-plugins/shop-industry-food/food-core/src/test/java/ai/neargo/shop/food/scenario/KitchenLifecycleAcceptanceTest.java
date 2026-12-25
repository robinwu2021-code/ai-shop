package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.food.dto.KitchenContracts.*;
import ai.neargo.shop.food.entity.*;
import ai.neargo.shop.food.mapper.FoodMappers.*;
import ai.neargo.shop.food.service.impl.KitchenTaskServiceImpl;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.food.DiningServiceEvent;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.mapper.MapperFactoryBean;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

/**
 * Uses the existing H2/MyBatis fixture (MySQL in disposable native mode), real KitchenTaskServiceImpl,
 * real shared idempotency, and a test JDBC outbox sink that joins the source transaction.
 * Entity-shaped tables exercise production predicates; this is not production migration validation.
 */
class KitchenLifecycleAcceptanceTest extends FoodWriteGuardFixture {
    @Test
    void createCoursePersistsHeldAndReplaysOnlyOriginalRequestAndActor() {
        runner().withUserConfiguration(Mappers.class).run(c -> {
            var f = kitchen(c);
            var req = new CourseReq("starter", 1);
            var created = f.service.createCourse("E", "S", "A", "C1", req, "create-course");
            assertThat(created.status()).isEqualTo("HELD");
            assertThat(created.checkNo()).isEqualTo("C1");
            assertThat(created.version()).isZero();
            assertThat(f.service.createCourse("E", "S", "A", "C1", req, "create-course")).isEqualTo(created);
            assertThatThrownBy(() -> f.service.createCourse("E", "S", "A", "C1", new CourseReq("main", 2), "create-course"))
                    .isInstanceOf(BizException.class);
            assertThatThrownBy(() -> f.service.createCourse("E", "S", "OTHER", "C1", req, "create-course"))
                    .isInstanceOf(BizException.class);
            assertThatThrownBy(() -> f.service.createCourse("E", "FOREIGN", "A", "C1", req, "foreign"))
                    .isInstanceOf(BizException.class);
            assertThat(f.count("fnb_course")).isEqualTo(1);
            assertThat(f.text("SELECT status FROM fnb_course")).isEqualTo("HELD");
            assertThat(f.count("sys_idempotent")).isEqualTo(1);
        });
    }

    @Test
    void holdAndSelectiveFireRespectCourseCheckSeatVersionAndHeldStartBoundary() {
        runner().withUserConfiguration(Mappers.class).run(c -> {
            var f = kitchen(c);
            f.course("COURSE", "C1", "FIRED");
            f.batch("B1", "C1", "S", "ACCEPTED");
            f.ticket("TICKET", "B1");
            f.line("L1", "B1", "SEAT1", "COURSE");
            f.line("L2", "B1", "SEAT2", "COURSE");
            f.task("T1", "TICKET", "L1", "MAKE", "QUEUED", "1", "0", "0", "0");
            f.task("T2", "TICKET", "L2", "MAKE", "QUEUED", "1", "0", "0", "0");
            // Even a corrupt cross-check course reference must not move another check's task.
            f.batch("BX", "C2", "S", "ACCEPTED"); f.ticket("TX", "BX");
            f.line("LX", "BX", "SEAT1", "COURSE");
            f.task("OTHER", "TX", "LX", "MAKE", "QUEUED", "1", "0", "0", "0");
            var held = f.service.actCourse("E", "S", "A", "COURSE", new CourseActionReq(0L, "HOLD", "wait for guest", null), "hold");
            assertThat(held.status()).isEqualTo("HELD");
            assertThat(held.version()).isEqualTo(1);
            assertThat(f.status("T1")).isEqualTo("HELD");
            assertThat(f.status("T2")).isEqualTo("HELD");
            assertThat(f.status("OTHER")).isEqualTo("QUEUED");
            assertThatThrownBy(() -> f.service.act("E", "S", "A", "T1", new TaskActionReq(1L, "START", BigDecimal.ONE, null), "held-start"))
                    .isInstanceOf(BizException.class);
            var req = new CourseActionReq(1L, "FIRE", null, List.of("SEAT1"));
            var fired = f.service.actCourse("E", "S", "A", "COURSE", req, "fire-one-seat");
            assertThat(fired.status()).isEqualTo("HELD"); // Remaining seat stays held.
            assertThat(fired.version()).isEqualTo(2);
            assertThat(f.service.actCourse("E", "S", "A", "COURSE", req, "fire-one-seat")).isEqualTo(fired);
            assertThat(f.status("T1")).isEqualTo("QUEUED");
            assertThat(f.status("T2")).isEqualTo("HELD");
            assertThat(f.status("OTHER")).isEqualTo("QUEUED");
            f.service.act("E", "S", "A", "T1", new TaskActionReq(2L, "START", BigDecimal.ONE, null), "start-fired");
            assertThat(f.qty("T1", "making_qty")).isEqualByComparingTo("1");
            assertThatThrownBy(() -> f.service.act("E", "S", "A", "T2", new TaskActionReq(1L, "START", BigDecimal.ONE, null), "other-seat-start"))
                    .isInstanceOf(BizException.class);
            assertThatThrownBy(() -> f.service.actCourse("E", "S", "A", "COURSE", new CourseActionReq(1L, "FIRE", null, null), "stale"))
                    .isInstanceOf(BizException.class);
            assertThatThrownBy(() -> f.service.actCourse("E", "FOREIGN", "A", "COURSE", new CourseActionReq(2L, "FIRE", null, null), "foreign"))
                    .isInstanceOf(BizException.class);
            assertThat(f.sql.queryForObject("SELECT COUNT(*) FROM fnb_kitchen_event WHERE event_type='START'", Long.class)).isEqualTo(1);
            assertThat(f.sql.queryForObject("SELECT COUNT(*) FROM fnb_kitchen_event WHERE event_type='FIRE'", Long.class)).isEqualTo(1);
            assertThat(f.qty("T2", "making_qty")).isEqualByComparingTo("0");
        });
    }

    /** 催菜只数不改任务：重送不多算，别的门店、商家的不算，上完就不在队列里 */
    @Test
    void theQueueTellsHowOftenAndWhenEachTaskWasUrged() {
        runner().withUserConfiguration(Mappers.class).run(c -> {
            var f = kitchen(c);
            f.batch("B1", "C1", "S", "ACCEPTED"); f.ticket("TICKET", "B1");
            f.line("L1", "B1", "SEAT1", null); f.line("L2", "B1", "SEAT1", null);
            f.task("URGED", "TICKET", "L1", "MAKE", "QUEUED", "1", "0", "0", "0");
            f.task("CALM", "TICKET", "L2", "MAKE", "QUEUED", "1", "0", "0", "0");
            f.batch("BX", "C2", "OTHER", "ACCEPTED"); f.ticket("TX", "BX"); f.line("LX", "BX", "SEAT1", null);
            f.task("ELSEWHERE", "TX", "LX", "MAKE", "QUEUED", "1", "0", "0", "0");
            f.service.act("E", "OTHER", "A", "ELSEWHERE", urge(0), "elsewhere");
            f.sql.update("INSERT INTO fnb_kitchen_event(tenant_no,entity_no,event_no,task_no,event_type,qty,created_at,version,deleted)"
                    + " VALUES('MAIN','FOREIGN','EVF','CALM','URGE',1,CURRENT_TIMESTAMP,0,0)");

            var before = java.time.Instant.now().minusSeconds(2);
            f.service.act("E", "S", "A", "URGED", urge(0), "first");
            f.service.act("E", "S", "A", "URGED", urge(0), "first");
            f.sql.update("UPDATE fnb_kitchen_event SET created_at=? WHERE task_no='URGED'", LocalDateTime.of(2026, 10, 25, 4, 1));
            assertThat(f.queued("URGED").urgeCount()).as("重送不多算").isEqualTo(1);
            assertThat(f.queued("URGED").lastUrgedAt()).isEqualTo("2026-10-25T04:01:00Z");
            f.service.act("E", "S", "A", "URGED", urge(1), "second");
            assertThat(f.queued("URGED").urgeCount()).isEqualTo(2);
            assertThat(f.queued("URGED").lastUrgedAt()).isBetween(before, java.time.Instant.now().plusSeconds(2));
            assertThat(f.queued("CALM").urgeCount()).as("别的商家的同号任务不算").isZero();
            assertThat(f.queued("CALM").lastUrgedAt()).isNull();
            assertThat(f.service.queue("E", "S", "STATION", null)).extracting(t -> t.taskNo())
                    .containsExactly("CALM", "URGED");

            f.service.act("E", "S", "A", "URGED", new TaskActionReq(2L, "START", BigDecimal.ONE, null), "start");
            assertThat(f.queued("URGED").urgeCount()).as("开始做不算催").isEqualTo(2);
            f.service.act("E", "S", "A", "URGED", new TaskActionReq(3L, "READY", BigDecimal.ONE, null), "ready");
            f.service.act("E", "S", "A", "URGED", new TaskActionReq(4L, "SERVE", BigDecimal.ONE, null), "serve");
            assertThat(f.service.queue("E", "S", "STATION", null)).extracting(t -> t.taskNo()).containsExactly("CALM");
        });
    }

    private static TaskActionReq urge(long version) {
        return new TaskActionReq(version, "URGE", BigDecimal.ONE, "guest waiting");
    }

    @Test
    void courseFailureOnLaterTaskRollsBackEarlierTaskEventsOutboxAndIdempotency() {
        runner().withUserConfiguration(Mappers.class).run(c -> {
            var f = kitchen(c);
            f.course("COURSE", "C1", "FIRED"); f.batch("B1", "C1", "S", "ACCEPTED"); f.ticket("TICKET", "B1");
            f.line("L1", "B1", "SEAT1", "COURSE"); f.line("L2", "B1", "SEAT2", "COURSE");
            f.task("A_FIRST", "TICKET", "L1", "MAKE", "QUEUED", "1", "0", "0", "0");
            f.task("Z_LATER", "TICKET", "L2", "MAKE", "MAKING", "1", "1", "0", "0");
            assertThatThrownBy(() -> f.service.actCourse("E", "S", "A", "COURSE", new CourseActionReq(0L, "HOLD", "wait", null), "bad-hold"))
                    .isInstanceOf(BizException.class);
            assertThat(f.status("A_FIRST")).isEqualTo("QUEUED");
            assertThat(f.status("Z_LATER")).isEqualTo("MAKING");
            assertThat(f.text("SELECT status FROM fnb_course")).isEqualTo("FIRED");
            assertThat(f.sql.queryForObject("SELECT version FROM fnb_course", Long.class)).isZero();
            assertThat(f.count("fnb_kitchen_event")).isZero();
            assertThat(f.count("kitchen_acceptance_outbox")).isZero();
            assertThat(f.count("sys_idempotent")).isZero();
        });
    }

    /** 一道里有退掉的、已经在做的，整道照样叫得起来，只动还在等叫的 */
    @Test
    void firingACourseSkipsDishesThatAreNoLongerWaiting() {
        runner().withUserConfiguration(Mappers.class).run(c -> {
            var f = kitchen(c);
            f.course("COURSE", "C1", "HELD"); f.batch("B1", "C1", "S", "ACCEPTED"); f.ticket("TICKET", "B1");
            for (String n : List.of("1", "2", "3", "4")) f.line("L" + n, "B1", "SEAT" + n, "COURSE");
            f.task("WAITING", "TICKET", "L1", "MAKE", "HELD", "1", "0", "0", "0");
            f.task("COOKING", "TICKET", "L2", "MAKE", "MAKING", "1", "1", "0", "0");
            f.task("EATEN", "TICKET", "L3", "MAKE", "SERVED", "1", "1", "1", "1");
            f.task("RETURNED", "TICKET", "L4", "MAKE", "VOIDED", "1", "0", "0", "0");
            var fired = f.service.actCourse("E", "S", "A", "COURSE", new CourseActionReq(0L, "FIRE", null, null), "fire");
            assertThat(fired.status()).isEqualTo("FIRED");
            assertThat(f.status("WAITING")).isEqualTo("QUEUED");
            assertThat(f.status("COOKING")).isEqualTo("MAKING");
            assertThat(f.status("EATEN")).isEqualTo("SERVED");
            assertThat(f.status("RETURNED")).isEqualTo("VOIDED");
            assertThat(f.count("fnb_kitchen_event")).isEqualTo(1);
        });
    }

    /** 整轮叫起：每道菜照旧一条事件，只有第一条带着这次要做的菜；先退的份数扣掉，打包这类不是做菜的不算。 */
    @Test
    void firingACourseHandsTheWholeListToOneEvent() {
        runner().withUserConfiguration(Mappers.class).run(c -> {
            var f = kitchen(c);
            f.course("COURSE", "C1", "HELD");
            f.batch("B1", "C1", "S", "ACCEPTED"); f.batch("B2", "C1", "S", "ACCEPTED");
            f.ticket("K1", "B1"); f.ticket("K2", "B2");
            for (String n : List.of("1", "2", "3")) f.line("L" + n, "B1", "SEAT", "COURSE");
            f.line("L4", "B2", "SEAT", "COURSE");
            f.task("T1", "K1", "L1", "MAKE", "HELD", "3", "0", "0", "0");
            f.sql.update("UPDATE fnb_kitchen_task SET void_qty=1 WHERE task_no='T1'");
            f.task("T2", "K1", "L2", "PACK", "HELD", "1", "0", "0", "0");
            f.task("T3", "K1", "L3", "MAKE", "VOIDED", "1", "0", "0", "0");
            f.task("T4", "K2", "L4", "MAKE", "HELD", "1", "0", "0", "0");
            var req = new CourseActionReq(0L, "FIRE", "guest ready", null);
            f.service.actCourse("E", "S", "A", "COURSE", req, "fire");
            f.service.actCourse("E", "S", "A", "COURSE", req, "fire");
            assertThat(f.published).extracting(DiningServiceEvent::taskNo).containsExactly("T1", "T2", "T4");
            assertThat(f.published).extracting(DiningServiceEvent::reason).containsOnly("guest ready");
            assertThat(f.published.getFirst().fired()).extracting(DiningServiceEvent.Fired::taskNo)
                    .containsExactly("T1", "T4");
            assertThat(f.published.getFirst().fired().getFirst().qty()).isEqualByComparingTo("2");
            assertThat(f.published.subList(1, 3)).allSatisfy(e -> assertThat(e.fired()).isEmpty());
        });
    }

    /** 选几道一次叫起：合成一份菜单；同一个键重送不再叫；有一道过期就都不动；不是同一桌的拒绝。 */
    @Test
    void firingPickedDishesIsAllOrNothing() {
        runner().withUserConfiguration(Mappers.class).run(c -> {
            var f = kitchen(c);
            f.batch("B1", "C1", "S", "ACCEPTED"); f.batch("B2", "C2", "S", "ACCEPTED");
            f.ticket("K1", "B1"); f.ticket("K2", "B2");
            for (String n : List.of("1", "2", "3")) f.line("L" + n, "B1", "SEAT", null);
            f.line("L4", "B2", "SEAT", null);
            for (String n : List.of("1", "2", "3")) f.task("T" + n, "K1", "L" + n, "MAKE", "HELD", "1", "0", "0", "0");
            f.task("T4", "K2", "L4", "MAKE", "HELD", "1", "0", "0", "0");
            for (var bad : List.of(List.of(new FireItem("T1", 0L), new FireItem("T2", 7L)),
                    List.of(new FireItem("T1", 0L), new FireItem("T4", 0L)),
                    List.of(new FireItem("T1", 0L), new FireItem("T1", 0L))))
                assertThatThrownBy(() -> f.service.fire("E", "S", "A", new BatchFireReq(bad), "bad" + bad.hashCode()))
                        .isInstanceOf(BizException.class);
            assertThat(f.status("T1")).isEqualTo("HELD");
            assertThat(f.published).isEmpty();
            var req = new BatchFireReq(List.of(new FireItem("T2", 0L), new FireItem("T1", 0L)));
            var done = f.service.fire("E", "S", "A", req, "pick");
            assertThat(done.events()).extracting(EventVO::taskNo).containsExactly("T1", "T2");
            assertThat(f.service.fire("E", "S", "A", req, "pick")).isEqualTo(done);
            assertThat(List.of(f.status("T1"), f.status("T2"), f.status("T3"))).containsExactly("QUEUED", "QUEUED", "HELD");
            assertThat(f.published).hasSize(2);
            assertThat(f.published.getFirst().fired()).extracting(DiningServiceEvent.Fired::taskNo)
                    .containsExactly("T1", "T2");
            assertThat(f.published.getLast().fired()).isEmpty();
            // 单独叫起一道：自己就是一份
            f.service.act("E", "S", "A", "T3", new TaskActionReq(0L, "FIRE", BigDecimal.ONE, null), "one");
            assertThat(f.published.getLast().fired()).extracting(DiningServiceEvent.Fired::taskNo).containsExactly("T3");
        });
    }

    @Test
    void assemblyAndPackingWaitForAllUpstreamComponentQuantitiesWithoutChangingTheirFacts() {
        runner().withUserConfiguration(Mappers.class).run(c -> {
            var f = kitchen(c);
            f.batch("B1", "C1", "S", "ACCEPTED"); f.ticket("TICKET", "B1"); f.line("L1", "B1", "SEAT1", null);
            f.task("MAKE1", "TICKET", "L1", "MAKE", "READY", "2", "2", "2", "0");
            f.task("MAKE2", "TICKET", "L1", "MAKE", "MAKING", "4", "4", "3", "0");
            f.sql.update("UPDATE fnb_kitchen_task SET component_no=task_no WHERE task_role='MAKE'");
            f.task("ASSEMBLE", "TICKET", "L1", "ASSEMBLE", "QUEUED", "1", "0", "0", "0");
            f.task("PACK", "TICKET", "L1", "PACK", "QUEUED", "1", "0", "0", "0");
            assertThatThrownBy(() -> f.service.act("E", "S", "A", "ASSEMBLE", new TaskActionReq(0L, "START", BigDecimal.ONE, null), "assemble-too-early"))
                    .isInstanceOf(BizException.class);
            assertThat(f.qty("ASSEMBLE", "making_qty")).isEqualByComparingTo("0");
            f.service.act("E", "S", "A", "MAKE2", new TaskActionReq(0L, "READY", BigDecimal.ONE, null), "finish-component");
            f.service.act("E", "S", "A", "ASSEMBLE", new TaskActionReq(0L, "START", BigDecimal.ONE, null), "assemble");
            assertThatThrownBy(() -> f.service.act("E", "S", "A", "PACK", new TaskActionReq(0L, "START", BigDecimal.ONE, null), "pack-too-early"))
                    .isInstanceOf(BizException.class);
            f.service.act("E", "S", "A", "ASSEMBLE", new TaskActionReq(1L, "READY", BigDecimal.ONE, null), "assembled");
            f.service.act("E", "S", "A", "PACK", new TaskActionReq(0L, "START", BigDecimal.ONE, null), "pack");
            assertThat(f.qty("PACK", "making_qty")).isEqualByComparingTo("1");
            assertThat(f.qty("MAKE1", "making_qty")).isEqualByComparingTo("2");
            assertThat(f.qty("MAKE1", "ready_qty")).isEqualByComparingTo("2");
            assertThat(f.qty("MAKE2", "making_qty")).isEqualByComparingTo("4");
            assertThat(f.qty("MAKE2", "ready_qty")).isEqualByComparingTo("4");
            assertThat(f.count("fnb_kitchen_task")).isEqualTo(4);
            assertThat(f.count("fnb_kitchen_event")).isEqualTo(4);
            assertThat(f.count("kitchen_acceptance_outbox")).isEqualTo(4);
        });
    }

    @Test
    void remakeRetainsOriginalProductionLossAndTicketReferenceAndReplaysWithoutDuplicateWork() {
        runner().withUserConfiguration(Mappers.class).run(c -> {
            var f = kitchen(c);
            f.batch("B1", "C1", "S", "ACCEPTED"); f.ticket("TICKET", "B1"); f.line("L1", "B1", "SEAT1", null);
            f.task("ORIGINAL", "TICKET", "L1", "MAKE", "MAKING", "3", "3", "2", "1");
            f.loss("LOSS1", "ORIGINAL", "1", "1");
            var req = new RemakeReq(0L, BigDecimal.ONE, "replace spoiled portion");
            var remake = f.service.remake("E", "S", "A", "ORIGINAL", req, "remake");
            assertThat(remake.kind()).isEqualTo("REMAKE");
            assertThat(remake.originalTicketNo()).isEqualTo("TICKET");
            assertThat(remake.batchNo()).isEqualTo("B1");
            assertThat(remake.tasks()).hasSize(1);
            var child = remake.tasks().getFirst();
            assertThat(child.taskNo()).isNotEqualTo("ORIGINAL");
            assertThat(child.qty()).isEqualByComparingTo("1");
            assertThat(child.makingQty()).isEqualByComparingTo("0");
            assertThat(child.readyQty()).isEqualByComparingTo("0");
            assertThat(f.sql.queryForObject("SELECT task_part_key FROM fnb_kitchen_task WHERE task_no=?", String.class, child.taskNo())).isEqualTo("ORIGINAL");
            assertThat(f.service.remake("E", "S", "A", "ORIGINAL", req, "remake")).isEqualTo(remake);
            assertThat(f.qty("ORIGINAL", "making_qty")).isEqualByComparingTo("3");
            assertThat(f.qty("ORIGINAL", "ready_qty")).isEqualByComparingTo("2");
            assertThat(f.qty("ORIGINAL", "served_qty")).isEqualByComparingTo("1");
            assertThat(f.sql.queryForObject("SELECT qty FROM fnb_kitchen_event WHERE event_no='LOSS1'", BigDecimal.class)).isEqualByComparingTo("1");
            assertThat(f.count("fnb_kitchen_ticket")).isEqualTo(2);
            assertThat(f.count("fnb_kitchen_task")).isEqualTo(2);
            assertThat(f.sql.queryForObject("SELECT COUNT(*) FROM fnb_kitchen_event WHERE event_type='REMAKE'", Long.class)).isEqualTo(1);
            assertThatThrownBy(() -> f.service.remake("E", "S", "A", "ORIGINAL", new RemakeReq(0L, new BigDecimal("0.25"), "replace spoiled portion"), "remake"))
                    .isInstanceOf(BizException.class);
            assertThatThrownBy(() -> f.service.remake("E", "S", "A", "ORIGINAL", new RemakeReq(0L, new BigDecimal("0.25"), "more than original loss"), "over-loss"))
                    .isInstanceOf(BizException.class);
            f.service.act("E", "S", "A", child.taskNo(), new TaskActionReq(0L, "START", BigDecimal.ONE, null), "start-remake");
            assertThat(f.sql.queryForObject("SELECT ticket_no FROM kitchen_acceptance_outbox WHERE action='START'", String.class)).isEqualTo(remake.ticketNo());
            assertThat(f.sql.queryForObject("SELECT qty FROM kitchen_acceptance_outbox WHERE action='START'", BigDecimal.class)).isEqualByComparingTo("1");
            assertThat(f.qty("ORIGINAL", "making_qty")).isEqualByComparingTo("3");
        });
    }

    /** 报损与重做一次做完：各记一条，一张重做单；同键重放不多记，换了内容或被拒绝的什么都不留 */
    @Test
    void lossAndRemakeAreRecordedTogetherOnce() {
        runner().withUserConfiguration(Mappers.class).run(c -> {
            var f = kitchen(c);
            f.batch("B1", "C1", "S", "ACCEPTED"); f.ticket("TICKET", "B1"); f.line("L1", "B1", "SEAT1", null);
            f.task("ORIGINAL", "TICKET", "L1", "MAKE", "MAKING", "3", "3", "2", "1");
            for (var refused : List.of(new LossRemakeReq("ORIGINAL", 1L, BigDecimal.ONE, "stale"),
                    new LossRemakeReq("ORIGINAL", 0L, new BigDecimal("3"), "more than left"),
                    new LossRemakeReq("ORIGINAL", 0L, BigDecimal.ONE, " ")))
                assertThatThrownBy(() -> f.service.lossRemake("E", "S", "A", refused, "refused"))
                        .isInstanceOf(BizException.class);
            assertThatThrownBy(() -> f.service.lossRemake("E", "FOREIGN", "A",
                    new LossRemakeReq("ORIGINAL", 0L, BigDecimal.ONE, "foreign"), "foreign"))
                    .isInstanceOf(BizException.class);
            assertThat(f.count("fnb_kitchen_event")).isZero();
            assertThat(f.count("fnb_kitchen_ticket")).isEqualTo(1);
            assertThat(f.count("kitchen_acceptance_outbox")).isZero();

            var req = new LossRemakeReq("ORIGINAL", 0L, BigDecimal.ONE, "打翻了");
            var made = f.service.lossRemake("E", "S", "A", req, "K1");
            assertThat(made.kind()).isEqualTo("REMAKE");
            assertThat(made.originalTicketNo()).isEqualTo("TICKET");
            assertThat(made.tasks()).singleElement().satisfies(t -> {
                assertThat(t.qty()).isEqualByComparingTo("1");
                assertThat(t.status()).isEqualTo("QUEUED");
            });
            assertThat(f.service.lossRemake("E", "S", "A", req, "K1")).isEqualTo(made);
            for (String key : List.of("K1", "K2"))
                assertThatThrownBy(() -> f.service.lossRemake("E", "S", "A",
                        new LossRemakeReq("ORIGINAL", 0L, BigDecimal.ONE, "做坏了"), key))
                        .isInstanceOf(BizException.class);
            assertThat(f.sql.queryForList("SELECT CONCAT(event_type,':',reason) FROM fnb_kitchen_event"
                    + " WHERE task_no='ORIGINAL' AND qty=1 ORDER BY id", String.class))
                    .containsExactly("LOSS:打翻了", "REMAKE:打翻了");
            assertThat(f.sql.queryForList("SELECT action FROM kitchen_acceptance_outbox", String.class))
                    .containsExactlyInAnyOrder("LOSS", "REMAKE");
            assertThat(f.count("fnb_kitchen_ticket")).isEqualTo(2);
            assertThat(f.count("fnb_kitchen_task")).isEqualTo(2);
        });
    }

    /** 同一把键先后用在报损与报损并重做上：后一个被拒绝、什么都不留，不会把前一个的结果当成自己的 */
    @Test
    void oneKeyIsNotSharedBetweenLossAndLossRemake() {
        runner().withUserConfiguration(Mappers.class).run(c -> {
            var f = kitchen(c);
            f.batch("B1", "C1", "S", "ACCEPTED"); f.ticket("TICKET", "B1");
            f.line("L1", "B1", "SEAT1", null); f.line("L2", "B1", "SEAT1", null);
            // 与正式库同名的唯一键
            f.sql.execute("CREATE UNIQUE INDEX uk_kitchen_event_operation ON fnb_kitchen_event(operation_key)");
            f.task("FIRST", "TICKET", "L1", "MAKE", "MAKING", "3", "3", "0", "0");
            f.task("SECOND", "TICKET", "L2", "MAKE", "MAKING", "3", "3", "0", "0");
            var loss = new TaskActionReq(0L, "LOSS", BigDecimal.ONE, "打翻了");
            f.service.act("E", "S", "A", "FIRST", loss, "K1");
            assertThatThrownBy(() -> f.service.lossRemake("E", "S", "A",
                    new LossRemakeReq("FIRST", 1L, BigDecimal.ONE, "打翻了"), "K1")).isInstanceOf(BizException.class);
            assertThat(f.count("fnb_kitchen_event")).isEqualTo(1);
            assertThat(f.count("fnb_kitchen_ticket")).isEqualTo(1);

            f.service.lossRemake("E", "S", "A", new LossRemakeReq("SECOND", 0L, BigDecimal.ONE, "打翻了"), "K2");
            assertThatThrownBy(() -> f.service.act("E", "S", "A", "SECOND",
                    new TaskActionReq(1L, "LOSS", BigDecimal.ONE, "打翻了"), "K2")).isInstanceOf(BizException.class);
            assertThat(f.sql.queryForList("SELECT CONCAT(task_no,':',event_type) FROM fnb_kitchen_event ORDER BY id",
                    String.class)).containsExactly("FIRST:LOSS", "SECOND:LOSS", "SECOND:REMAKE");
        });
    }

    @Test
    void remakeRejectsStaleVersionMissingLossForeignStoreAndNonpositiveQuantityWithoutFacts() {
        runner().withUserConfiguration(Mappers.class).run(c -> {
            var f = kitchen(c);
            f.batch("B1", "C1", "S", "ACCEPTED"); f.ticket("TICKET", "B1"); f.line("L1", "B1", "SEAT1", null);
            f.task("ORIGINAL", "TICKET", "L1", "MAKE", "MAKING", "3", "3", "2", "1");
            assertThatThrownBy(() -> f.service.remake("E", "S", "A", "ORIGINAL", new RemakeReq(1L, BigDecimal.ONE, "stale"), "stale"))
                    .isInstanceOf(BizException.class);
            assertThatThrownBy(() -> f.service.remake("E", "S", "A", "ORIGINAL", new RemakeReq(0L, BigDecimal.ONE, "no loss evidence"), "no-loss"))
                    .isInstanceOf(BizException.class);
            assertThatThrownBy(() -> f.service.remake("E", "FOREIGN", "A", "ORIGINAL", new RemakeReq(0L, BigDecimal.ONE, "foreign"), "foreign"))
                    .isInstanceOf(BizException.class);
            assertThatThrownBy(() -> f.service.remake("E", "S", "A", "ORIGINAL", new RemakeReq(0L, BigDecimal.ZERO, "zero"), "zero"))
                    .isInstanceOf(BizException.class);
            assertThat(f.count("fnb_kitchen_ticket")).isEqualTo(1);
            assertThat(f.count("fnb_kitchen_task")).isEqualTo(1);
            assertThat(f.count("fnb_kitchen_event")).isZero();
            assertThat(f.count("kitchen_acceptance_outbox")).isZero();
            assertThat(f.count("sys_idempotent")).isZero();
        });
    }

    @Test
    void boundBatchCannotDispatchEvenWhenHistoricalAcceptedAtIsPresent() {
        runner().withUserConfiguration(Mappers.class).run(c -> {
            var f = kitchen(c); f.batch("B1", "C1", "S", "BOUND");
            assertThatThrownBy(() -> f.service.accepted("E", "S", "B1", "accepted-event"))
                    .isInstanceOf(BizException.class);
            assertThat(f.count("fnb_kitchen_ticket")).isZero();
            assertThat(f.count("fnb_kitchen_task")).isZero();
        });
    }

    @Test
    void startConsumesOriginalCommittedEventOutsideTransactionAndReplayDoesNotRepeat() {
        runner().withUserConfiguration(Mappers.class).run(c -> {
            var f = kitchen(c);
            f.batch("B1", "C1", "S", "ACCEPTED"); f.ticket("TICKET", "B1"); f.line("L1", "B1", "SEAT1", null);
            f.task("T1", "TICKET", "L1", "MAKE", "QUEUED", "1", "0", "0", "0");
            var owner = org.mockito.Mockito.mock(ai.neargo.shop.food.service.ProductionConsumptionService.class);
            var factory = new org.springframework.beans.factory.support.DefaultListableBeanFactory();
            factory.registerSingleton("production", owner);
            f.service.configureProduction(factory.getBeanProvider(ai.neargo.shop.food.service.ProductionConsumptionService.class));
            var calls = new java.util.concurrent.atomic.AtomicInteger();
            org.mockito.Mockito.when(owner.consume(org.mockito.ArgumentMatchers.eq("E"), org.mockito.ArgumentMatchers.eq("S"),
                    org.mockito.ArgumentMatchers.eq("A"), org.mockito.ArgumentMatchers.anyString())).thenAnswer(i -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                assertThat(f.sql.queryForObject("SELECT event_type FROM fnb_kitchen_event WHERE event_no=?", String.class, (String) i.getArgument(3)))
                        .isEqualTo("START");
                calls.incrementAndGet(); return null;
            });
            var req = new TaskActionReq(0L, "START", BigDecimal.ONE, null);
            var result = f.service.act("E", "S", "A", "T1", req, "direct-start");
            assertThat(f.service.act("E", "S", "A", "T1", req, "direct-start")).isEqualTo(result);
            assertThat(calls).hasValue(1);
            assertThat(f.count("fnb_kitchen_event")).isEqualTo(1);
        });
    }

    @Test
    void rolledBackStartDoesNotConsumeAndTransportFailureKeepsCommittedSource() {
        runner().withUserConfiguration(Mappers.class).run(c -> {
            var f = kitchen(c);
            f.batch("B1", "C1", "S", "ACCEPTED"); f.ticket("TICKET", "B1"); f.line("L1", "B1", "SEAT1", null);
            f.task("T1", "TICKET", "L1", "MAKE", "QUEUED", "1", "0", "0", "0");
            var owner = org.mockito.Mockito.mock(ai.neargo.shop.food.service.ProductionConsumptionService.class);
            var factory = new org.springframework.beans.factory.support.DefaultListableBeanFactory();
            factory.registerSingleton("production", owner);
            f.service.configureProduction(factory.getBeanProvider(ai.neargo.shop.food.service.ProductionConsumptionService.class));
            var tx = new org.springframework.transaction.support.TransactionTemplate(c.getBean(PlatformTransactionManager.class));
            tx.executeWithoutResult(status -> {
                f.service.act("E", "S", "A", "T1", new TaskActionReq(0L, "START", BigDecimal.ONE, null), "rollback-start");
                status.setRollbackOnly();
            });
            org.mockito.Mockito.verifyNoInteractions(owner);
            assertThat(f.count("fnb_kitchen_event")).isZero();
            org.mockito.Mockito.when(owner.consume(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
                    org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString())).thenThrow(new IllegalStateException("transport unavailable"));
            f.service.act("E", "S", "A", "T1", new TaskActionReq(0L, "START", BigDecimal.ONE, null), "committed-start");
            assertThat(f.count("fnb_kitchen_event")).isEqualTo(1);
            assertThat(f.qty("T1", "making_qty")).isEqualByComparingTo("1");
        });
    }

    @Test
    void actualMissingSourceQueryRespectsOriginalScopeRoleActionAndExistingReceipts() {
        runner().withUserConfiguration(Mappers.class).run(c -> {
            var f = kitchen(c);
            ReceiptTable.create(f.sql);
            for (String n : List.of("1", "2", "3", "4")) {
                f.batch("B" + n, "C1", "2".equals(n) ? "S2" : "S", "ACCEPTED");
                f.ticket("K" + n, "B" + n); f.line("L" + n, "B" + n, "SEAT1", null);
                f.task("T" + n, "K" + n, "L" + n, "MAKE", "QUEUED", "1", "0", "0", "0");
                f.sql.update("INSERT INTO fnb_kitchen_event(tenant_no,entity_no,event_no,task_no,event_type,qty,version,deleted) VALUES('MAIN','E',?,?,'START',1,0,0)", "EV" + n, "T" + n);
            }
            f.sql.update("UPDATE fnb_kitchen_task SET task_role='PACK' WHERE task_no='T3'");
            f.sql.update("UPDATE fnb_kitchen_event SET deleted=1 WHERE event_no='EV4'");
            // 原是一条跨库联表 SQL，拆库后由 ProductionSourceQuery 分三次查询合并；断言不变。
            var mapper = new ai.neargo.shop.food.service.support.ProductionSourceQuery(
                    c.getBean(KitchenEventMapper.class), c.getBean(OrderBatchMapper.class),
                    c.getBean(OrderLineMapper.class), new ai.neargo.shop.food.service.support.ProductionMarks(
                            ProductionFixture.receipts(f.sql.getDataSource()), c.getBean(ObjectMapper.class)));
            assertThat(mapper.unconsumed(1)).extracting(ai.neargo.shop.food.service.support.ProductionSourceQuery.Source::eventNo).containsExactly("EV1");
            assertThat(mapper.unconsumed(10)).extracting(ai.neargo.shop.food.service.support.ProductionSourceQuery.Source::storeNo).containsExactly("S", "S2");
            var pending = mapper.pending("E", "S", 0, 1);
            assertThat(pending).singleElement().satisfies(v -> {
                assertThat(v.sourceEventNo()).isEqualTo("EV1");
                assertThat(v.status()).isEqualTo("NOT_STARTED");
            });
            assertThat(mapper.pending("E", "S", pending.getFirst().sourceId(), 100)).isEmpty();
            assertThat(mapper.pending("OTHER", "S", 0, 100)).isEmpty();
            assertThat(mapper.pending("E", "OTHER", 0, 100)).isEmpty();
            assertThat(mapper.pending("E", "S2", 0, 100))
                    .extracting(ai.neargo.shop.food.dto.ProductionContracts.PendingVO::sourceEventNo)
                    .containsExactly("EV2");

            productionMark(f.sql, "OTHER", "S2", "EV2", "BLOCKED", 1);
            productionMark(f.sql, "MAIN", "WRONG", "EV2", "BLOCKED", 1);
            productionMark(f.sql, "MAIN", "S", "EV1", "BLOCKED", 1);
            assertThat(mapper.unconsumed(10)).extracting(ai.neargo.shop.food.service.support.ProductionSourceQuery.Source::eventNo).containsExactly("EV2");
            assertThat(mapper.pending("E", "S", 0, 100))
                    .extracting(ai.neargo.shop.food.dto.ProductionContracts.PendingVO::status)
                    .containsExactly("BLOCKED");
            f.sql.update("UPDATE fnb_order_batch SET status='CANCELLED' WHERE batch_no='B1'");
            assertThat(mapper.pending("E", "S", 0, 100))
                    .extracting(ai.neargo.shop.food.dto.ProductionContracts.PendingVO::status)
                    .containsExactly("BLOCKED");
            f.sql.update("UPDATE fnb_operation_receipt SET result_json=REPLACE(result_json,'BLOCKED','CONFIRMED') WHERE tenant_no='MAIN' AND store_no='S'");
            assertThat(mapper.pending("E", "S", 0, 100)).isEmpty();

            f.sql.update("UPDATE fnb_order_batch SET status='CANCELLED' WHERE batch_no='B2'");
            assertThat(mapper.unconsumed(10)).isEmpty();
        });
    }

    @Test
    void unresolvedPendingRowsCannotStarveAnotherStoresFirstConsumption() {
        runner().withUserConfiguration(Mappers.class).run(c -> {
            var f = kitchen(c);
            ReceiptTable.create(f.sql);
            f.batch("B1", "C1", "S", "ACCEPTED"); f.ticket("K1", "B1"); f.line("L1", "B1", "SEAT1", null);
            f.task("T1", "K1", "L1", "MAKE", "QUEUED", "1", "0", "0", "0");
            f.sql.update("INSERT INTO fnb_kitchen_event(tenant_no,entity_no,event_no,task_no,event_type,qty,version,deleted) VALUES('MAIN','E','NEW','T1','START',1,0,0)");
            for (int n = 0; n < 4; n++) productionMark(f.sql, "MAIN", "OLD_STORE", "OLD" + n, "UNKNOWN", 0);
            var original = new ai.neargo.shop.food.service.impl.ProductionConsumptionServiceImpl(
                    ProductionFixture.receipts(f.sql.getDataSource()),
                    c.getBean(OrderBatchMapper.class), c.getBean(OrderLineMapper.class), c.getBean(KitchenTicketMapper.class),
                    c.getBean(KitchenTaskMapper.class), c.getBean(KitchenEventMapper.class), c.getBean(ConfigRevisionMapper.class),
                    org.mockito.Mockito.mock(ai.neargo.shop.spi.user.StoreCardQueryPort.class), null,
                    c.getBean(ObjectMapper.class), c.getBean(PlatformTransactionManager.class));
            var service = org.mockito.Mockito.spy(original);
            var calls = new ArrayList<String>();
            org.mockito.Mockito.doAnswer(i -> {
                String event = i.getArgument(3); calls.add(event);
                var result = org.mockito.Mockito.mock(ai.neargo.shop.food.dto.ProductionContracts.ConsumptionVO.class);
                org.mockito.Mockito.when(result.consumptionPending()).thenReturn(!"NEW".equals(event));
                return result;
            }).when(service).consume(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
                    org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString());
            assertThat(service.recover(4).processed()).isEqualTo(1);
            assertThat(calls).contains("NEW").hasSize(4);
        });
    }

    /** 扣料处理标记；finished 为 0 时还没有结果，恢复作业会捡起来。 */
    private static void productionMark(JdbcTemplate sql, String tenant, String store, String event, String status, int finished) {
        sql.update("INSERT INTO fnb_operation_receipt(tenant_no,entity_no,store_no,operation_no,object_type,object_no,action,"
                + "request_no,request_hash,result_hash,result_json,operator_no) VALUES(?,'E',?,?,'PRODUCTION',?,'CONSUME',?,'h',?,?,'A')",
                tenant, store, "F-" + tenant + store + event, event, event, finished == 1 ? "h" : null,
                "{\"status\":\"" + status + "\"}");
    }

    Kitchen kitchen(org.springframework.boot.test.context.assertj.AssertableApplicationContext c) {
        var db = prepare(c).sql();
        table(db, FnbCheck.class, "fnb_check"); table(db, FnbOrderBatch.class, "fnb_order_batch");
        table(db, FnbOrderLine.class, "fnb_order_line"); table(db, FnbOrderComponent.class, "fnb_order_component");
        table(db, FnbKitchenTicket.class, "fnb_kitchen_ticket"); table(db, FnbKitchenTask.class, "fnb_kitchen_task");
        table(db, FnbKitchenEvent.class, "fnb_kitchen_event"); table(db, FnbCourse.class, "fnb_course");
        IndustrySchema.create(db.getDataSource(), "ind_config_revision");
        db.execute("CREATE TABLE kitchen_acceptance_outbox(event_no VARCHAR(32),task_no VARCHAR(32),ticket_no VARCHAR(32),action VARCHAR(32),qty DECIMAL(24,6))");
        // Test transport sink: real JDBC writes prove event publication shares business rollback.
        var published = new ArrayList<DiningServiceEvent>();
        OutboxPublisher outbox = (event, options) -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            var e = (DiningServiceEvent) event;
            db.update("INSERT INTO kitchen_acceptance_outbox VALUES (?,?,?,?,?)", e.eventNo(), e.taskNo(), e.ticketNo(), e.action(), e.qty());
            published.add(e);
            return null;
        };
        var service = new KitchenTaskServiceImpl(c.getBean(OrderBatchMapper.class), c.getBean(OrderLineMapper.class), c.getBean(OrderComponentMapper.class), c.getBean(ConfigRevisionMapper.class), c.getBean(KitchenTicketMapper.class), c.getBean(KitchenTaskMapper.class), c.getBean(KitchenEventMapper.class), c.getBean(CourseMapper.class), c.getBean(CheckMapper.class), c.getBean(ReturnItemMapper.class), c.getBean(RequestIdempotencyPort.class), c.getBean(ObjectMapper.class), c.getBean(PlatformTransactionManager.class), outbox);
        var f = new Kitchen(db, service, published);
        for (String check : List.of("C1", "C2")) db.update("INSERT INTO fnb_check(tenant_no,entity_no,store_no,check_no,status,version,deleted) VALUES ('MAIN','E','S',?,'OPEN',0,0)", check);
        return f;
    }

    record Kitchen(JdbcTemplate sql, KitchenTaskServiceImpl service, List<DiningServiceEvent> published) {
        void batch(String no, String check, String store, String status) {
            sql.update("INSERT INTO fnb_order_batch(tenant_no,entity_no,store_no,batch_no,check_no,status,accepted_at,version,deleted) VALUES ('MAIN','E',?,?,?,?,?,0,0)", store,no,check,status,LocalDateTime.of(2026,10,25,0,0));
        }
        void ticket(String no, String batch) {
            sql.update("INSERT INTO fnb_kitchen_ticket(tenant_no,entity_no,ticket_no,batch_no,kind,status,version,deleted) VALUES ('MAIN','E',?,?,'MAKE','QUEUED',0,0)",no,batch);
        }
        void line(String no, String batch, String seat, String course) {
            sql.update("INSERT INTO fnb_order_line(tenant_no,entity_no,food_line_no,batch_no,seat_no,course_no,qty,unit,version,deleted) VALUES ('MAIN','E',?,?,?,?,1,'EA',0,0)",no,batch,seat,course);
        }
        void course(String no, String check, String status) {
            sql.update("INSERT INTO fnb_course(tenant_no,entity_no,course_no,check_no,name,sequence_no,status,version,deleted) VALUES ('MAIN','E',?,?,'course',1,?,0,0)",no,check,status);
        }
        void task(String no,String ticket,String line,String role,String status,String qty,String making,String ready,String served) {
            sql.update("INSERT INTO fnb_kitchen_task(tenant_no,entity_no,task_no,ticket_no,food_line_no,station_no,route_version,task_role,status,qty,making_qty,ready_qty,served_qty,void_qty,version,deleted) VALUES ('MAIN','E',?,?,?,'STATION',1,?,?,?,?,?,?,0,0,0)",no,ticket,line,role,status,new BigDecimal(qty),new BigDecimal(making),new BigDecimal(ready),new BigDecimal(served));
        }
        void loss(String no,String task,String qty,String readyLoss) {
            sql.update("INSERT INTO fnb_kitchen_event(tenant_no,entity_no,event_no,task_no,event_type,qty,ready_loss_qty,version,deleted) VALUES ('MAIN','E',?,?,'LOSS',?,?,0,0)",no,task,new BigDecimal(qty),new BigDecimal(readyLoss));
        }
        ai.neargo.shop.food.dto.KitchenContracts.TaskVO queued(String task) {
            return service.queue("E", "S", null, null).stream().filter(t -> t.taskNo().equals(task)).findFirst().orElseThrow();
        }
        long count(String table) { return sql.queryForObject("SELECT COUNT(*) FROM "+table,Long.class); }
        String text(String query) { return sql.queryForObject(query,String.class); }
        String status(String task) { return sql.queryForObject("SELECT status FROM fnb_kitchen_task WHERE task_no=?",String.class,task); }
        BigDecimal qty(String task,String column) { return sql.queryForObject("SELECT "+column+" FROM fnb_kitchen_task WHERE task_no=?",BigDecimal.class,task); }
    }

    static void table(JdbcTemplate sql,Class<?> entity,String table) {
        var columns = new ArrayList<String>();
        for (Class<?> type=entity;type!=Object.class;type=type.getSuperclass()) for (var field:type.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) continue;
            String name=field.getName().replaceAll("([a-z0-9])([A-Z])","$1_$2").toLowerCase(Locale.ROOT);
            var mapped=field.getAnnotation(com.baomidou.mybatisplus.annotation.TableField.class);
            if(mapped!=null&&!mapped.value().isEmpty()) name=mapped.value();
            Class<?> value=field.getType();
            // Keep ordinary fields bounded on MySQL; only structured documents need TEXT.
            // Making every field a large VARCHAR exceeds both column and total-row limits.
            boolean document = name.endsWith("_snapshot")
                    || List.of("frozen_request", "config_revision_nos", "quota_claim_refs", "scope_store_nos").contains(name);
            String data=name.equals("id")?"BIGINT AUTO_INCREMENT PRIMARY KEY":value==LocalDateTime.class?"TIMESTAMP":value==LocalDate.class?"DATE":value==BigDecimal.class?"DECIMAL(24,6)":value==Long.class||value==Integer.class?"BIGINT":document?"TEXT":"VARCHAR(255)";
            columns.add(name+" "+data);
        }
        sql.execute("CREATE TABLE "+table+" ("+String.join(",",columns)+")");
    }
    static <T> MapperFactoryBean<T> mapper(Class<T> type,SqlSessionTemplate template) {
        var bean=new MapperFactoryBean<>(type); bean.setSqlSessionTemplate(template); return bean;
    }
    @Configuration(proxyBeanMethods=false)
    static class Mappers {
        @Bean MapperFactoryBean<OrderBatchMapper> batchMapper(@Qualifier("foodSqlSessionTemplate") SqlSessionTemplate t) { return mapper(OrderBatchMapper.class,t); }
        @Bean MapperFactoryBean<OrderLineMapper> lineMapper(@Qualifier("foodSqlSessionTemplate") SqlSessionTemplate t) { return mapper(OrderLineMapper.class,t); }
        @Bean MapperFactoryBean<OrderComponentMapper> componentMapper(@Qualifier("foodSqlSessionTemplate") SqlSessionTemplate t) { return mapper(OrderComponentMapper.class,t); }
        @Bean MapperFactoryBean<ConfigRevisionMapper> revisionMapper(@Qualifier("foodSqlSessionTemplate") SqlSessionTemplate t) { return mapper(ConfigRevisionMapper.class,t); }
        @Bean MapperFactoryBean<KitchenTicketMapper> ticketMapper(@Qualifier("foodSqlSessionTemplate") SqlSessionTemplate t) { return mapper(KitchenTicketMapper.class,t); }
        @Bean MapperFactoryBean<KitchenTaskMapper> taskMapper(@Qualifier("foodSqlSessionTemplate") SqlSessionTemplate t) { return mapper(KitchenTaskMapper.class,t); }
        @Bean MapperFactoryBean<KitchenEventMapper> eventMapper(@Qualifier("foodSqlSessionTemplate") SqlSessionTemplate t) { return mapper(KitchenEventMapper.class,t); }
        @Bean MapperFactoryBean<CourseMapper> courseMapper(@Qualifier("foodSqlSessionTemplate") SqlSessionTemplate t) { return mapper(CourseMapper.class,t); }
        @Bean MapperFactoryBean<CheckMapper> checkMapper(@Qualifier("foodSqlSessionTemplate") SqlSessionTemplate t) { return mapper(CheckMapper.class,t); }
        @Bean MapperFactoryBean<ReturnItemMapper> returnItemMapper(@Qualifier("foodSqlSessionTemplate") SqlSessionTemplate t) { return mapper(ReturnItemMapper.class,t); }
    }
}
