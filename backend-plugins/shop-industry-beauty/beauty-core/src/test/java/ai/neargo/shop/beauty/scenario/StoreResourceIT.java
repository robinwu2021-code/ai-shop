package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.dto.AppointmentItemReq;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.CreateStoreResourceReq;
import ai.neargo.shop.beauty.dto.MyAppointmentVO;
import ai.neargo.shop.beauty.dto.PreviewMyAppointmentReq;
import ai.neargo.shop.beauty.dto.StoreResourceVO;
import ai.neargo.shop.beauty.dto.UpdatePersonnelSkillsReq;
import ai.neargo.shop.beauty.dto.UpdateStoreResourceReq;
import ai.neargo.shop.beauty.dto.UpdateWeeklyScheduleReq;
import ai.neargo.shop.beauty.dto.WeeklyScheduleVO;
import ai.neargo.shop.beauty.service.AppointmentService;
import ai.neargo.shop.beauty.service.StoreResourceService;
import ai.neargo.shop.beauty.service.impl.StoreResourceServiceImpl;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/** 房间、每周班表、技师技能的维护（TDD-美业加项撤单与排班维护 AC9、AC10；真实 MySQL，改完用真实匹配去约）。 */
class StoreResourceIT extends StoreSaleFixture {
    private static final List<Integer> EVERY_DAY = List.of(1, 2, 3, 4, 5, 6, 7);
    private static final ZoneId TAIPEI = ZoneId.of("Asia/Taipei");
    private static final UpdateWeeklyScheduleReq.Rule ALL_DAY =
            new UpdateWeeklyScheduleReq.Rule(EVERY_DAY, "00:00", "00:00");

    /** AC9：新技师从没有资源行开始，存了班表与技能就能约；班表空了就约不到。 */
    @Test
    void newTechnicianBecomesBookableOnceScheduledAndSkilled() {
        withoutSecondTechnician();
        business().run(context -> {
            var service = context.getBean(StoreResourceService.class);
            var empty = service.schedule("E", "S", "P2", null);
            assertThat(empty.revision()).isZero();
            assertThat(empty.resourceNo()).isNull();
            assertThat(empty.timezone()).isEqualTo("Asia/Taipei");

            var scheduled = service.updateSchedule("E", "S", forPerson("P2", 0, ALL_DAY));
            assertThat(scheduled.resourceNo()).isNotBlank();
            assertThat(scheduled.rules()).containsExactly(
                    new WeeklyScheduleVO.Rule(EVERY_DAY, "00:00", "00:00", "Asia/Taipei"));
            assertThatThrownBy(() -> book(context, "P2", "NO-SKILL")).isInstanceOf(BizException.class);

            var skills = service.updateSkills("E", "S", "A",
                    new UpdatePersonnelSkillsReq("P2", scheduled.revision(), List.of("G")));
            assertThat(skills.revision()).isGreaterThan(scheduled.revision());
            assertThat(skills.skills()).singleElement().satisfies(skill -> {
                assertThat(skill.goodsNo()).isEqualTo("G");
                assertThat(skill.storeNo()).isEqualTo("S");
            });
            assertThat(service.skills("E", "S", "P2")).isEqualTo(skills);
            assertThat(book(context, "P2", "OK").status()).isEqualTo("CONFIRMED");
        });
    }

    /** AC9：按门店当地时间解释；跨夜的规则也算；空组之后约不到。 */
    @Test
    void scheduleIsReadInStoreTimeAndReplacesTheWholeSet() {
        business().run(context -> {
            var service = context.getBean(StoreResourceService.class);
            long revision = service.schedule("E", "S", "P1", null).revision();
            // 预约在 UTC 10:00 = 台北 18:00
            var evening = service.updateSchedule("E", "S", forPerson("P1", revision,
                    new UpdateWeeklyScheduleReq.Rule(EVERY_DAY, "17:00", "02:00")));
            assertThat(count("SELECT COUNT(*) FROM rsv_schedule_rule WHERE resource_no='R1' AND status='ACTIVE'"))
                    .isOne();
            assertThat(count("SELECT end_day_offset FROM rsv_schedule_rule WHERE resource_no='R1' AND status='ACTIVE'"))
                    .isOne();
            var morning = service.updateSchedule("E", "S", forPerson("P1", evening.revision(),
                    new UpdateWeeklyScheduleReq.Rule(EVERY_DAY, "09:00", "12:00")));
            assertThatThrownBy(() -> book(context, "P1", "MORNING")).isInstanceOf(BizException.class);
            var again = service.updateSchedule("E", "S", forPerson("P1", morning.revision(),
                    new UpdateWeeklyScheduleReq.Rule(EVERY_DAY, "17:00", "02:00")));
            assertThat(book(context, "P1", "EVENING").status()).isEqualTo("CONFIRMED");
            // 旧版本号再存：冲突
            conflicts(() -> service.updateSchedule("E", "S", forPerson("P1", again.revision() - 1, ALL_DAY)));
        });
    }

    /** AC10：缩短后盖不住已有预约的拒绝，原班表不变；盖得住的可以缩。 */
    @Test
    void scheduleCannotUncoverALiveBooking() {
        business().run(context -> {
            var service = context.getBean(StoreResourceService.class);
            book(context, "P1", "BOOK");
            var before = service.schedule("E", "S", "P1", null);
            conflict(() -> service.updateSchedule("E", "S", forPerson("P1", before.revision(),
                    new UpdateWeeklyScheduleReq.Rule(EVERY_DAY, "09:00", "12:00"))),
                    StoreResourceServiceImpl.BOOKINGS_AFFECTED);
            conflict(() -> service.updateSchedule("E", "S", forPerson("P1", before.revision())),
                    StoreResourceServiceImpl.BOOKINGS_AFFECTED);
            assertThat(service.schedule("E", "S", "P1", null)).isEqualTo(before);

            var local = start.atZoneSameInstant(TAIPEI);
            var time = DateTimeFormatter.ofPattern("HH:mm");
            service.updateSchedule("E", "S", forPerson("P1", before.revision(), new UpdateWeeklyScheduleReq.Rule(
                    List.of(local.getDayOfWeek().getValue()), time.format(local.minusMinutes(5)),
                    time.format(local.plusMinutes(25)))));
        });
    }

    /** AC10：与同一技师在别的门店的班表重叠时拒绝（否则引擎对他一段都展不开）。 */
    @Test
    void scheduleCannotOverlapAnotherStore() {
        sql.update("UPDATE rsv_schedule_rule SET store_no='T',start_minute=0,end_minute=540,end_day_offset=0"
                + " WHERE resource_no='R1'"); // T 店 UTC 00:00–09:00 = 台北 08:00–17:00
        business().run(context -> {
            var service = context.getBean(StoreResourceService.class);
            conflict(() -> service.updateSchedule("E", "S", forPerson("P1", 0,
                    new UpdateWeeklyScheduleReq.Rule(EVERY_DAY, "12:00", "20:00"))),
                    StoreResourceServiceImpl.SCHEDULE_OVERLAP);
            service.updateSchedule("E", "S", forPerson("P1", 0,
                    new UpdateWeeklyScheduleReq.Rule(EVERY_DAY, "17:00", "23:00")));
            assertThat(book(context, "P1", "BOOK").status()).isEqualTo("CONFIRMED");
        });
    }

    /** AC10：有未完成预约要用的技能撤不掉；没有预约的能撤，撤完约不到；没发布的项目加不上。 */
    @Test
    void skillInUseCannotBeRevoked() {
        business().run(context -> {
            var service = context.getBean(StoreResourceService.class);
            book(context, "P1", "BOOK");
            long first = service.skills("E", "S", "P1").revision();
            conflict(() -> service.updateSkills("E", "S", "A",
                    new UpdatePersonnelSkillsReq("P1", first, List.of())), StoreResourceServiceImpl.BOOKINGS_AFFECTED);
            assertThat(service.skills("E", "S", "P1").skills()).hasSize(1);

            long second = service.skills("E", "S", "P2").revision();
            fails(ErrorCode.NOT_FOUND, () -> service.updateSkills("E", "S", "A",
                    new UpdatePersonnelSkillsReq("P2", second, List.of("G", "UNPUBLISHED"))));
            service.updateSkills("E", "S", "A", new UpdatePersonnelSkillsReq("P2", second, List.of()));
            assertThatThrownBy(() -> book(context, "P2", "REVOKED")).isInstanceOf(BizException.class);
        });
    }

    /** 不在本店任职的人、别店的房间都当作不存在。 */
    @Test
    void unknownPeopleAndForeignRoomsAreNotFound() {
        sql.update("INSERT INTO rsv_resource (tenant_no,entity_no,resource_no,store_no,resource_type,name,capacity,"
                + "status) VALUES ('MAIN','E','FOREIGN','T','ROOM','别店',1,'ACTIVE')");
        business().run(context -> {
            var service = context.getBean(StoreResourceService.class);
            fails(ErrorCode.NOT_FOUND, () -> service.schedule("E", "S", "GONE", null));
            fails(ErrorCode.NOT_FOUND, () -> service.schedule("E", "S", null, "FOREIGN"));
            fails(ErrorCode.NOT_FOUND, () -> service.schedule("E", "S", null, "R1")); // 技师按人维护
            fails(ErrorCode.NOT_FOUND, () -> service.updateResource("E", "S",
                    new UpdateStoreResourceReq("FOREIGN", 0, "改名", 1, "ACTIVE")));
            assertThat(service.resources("E", "S")).isEmpty();
        });
    }

    /** AC9、AC10：建房间马上能约；有预约时不能停用、不能减到占用以下，可以加大，加大后照常再约。 */
    @Test
    void roomIsBookableAtOnceAndProtectedWhileBooked() {
        sql.update("UPDATE prd_fulfillment_requirement SET resource_type='ROOM',skill_goods_no=NULL");
        business().run(context -> {
            var service = context.getBean(StoreResourceService.class);
            var request = new CreateStoreResourceReq("ROOM", "一号房", 2);
            var room = service.createResource("E", "S", "A", request, "ROOM");
            assertThat(service.createResource("E", "S", "A", request, "ROOM")).isEqualTo(room);
            assertThat(service.resources("E", "S")).containsExactly(room);
            assertThat(service.schedule("E", "S", null, room.resourceNo()).rules()).hasSize(1);

            assertThat(book(context, null, "ONE").status()).isEqualTo("CONFIRMED");
            assertThat(book(context, null, "TWO").status()).isEqualTo("CONFIRMED");
            conflict(() -> change(service, room, 2, "SUSPENDED"), StoreResourceServiceImpl.BOOKINGS_AFFECTED);
            conflict(() -> change(service, room, 1, "ACTIVE"), StoreResourceServiceImpl.BOOKINGS_AFFECTED);
            assertThatThrownBy(() -> book(context, null, "FULL")).isInstanceOf(BizException.class);
            var bigger = change(service, room, 3, "ACTIVE");
            assertThat(bigger.revision()).isGreaterThan(room.revision());
            assertThat(book(context, null, "THREE").status()).isEqualTo("CONFIRMED");
            conflicts(() -> change(service, room, 3, "ACTIVE")); // 旧版本号
        });
    }

    /** 没有预约的房间可以停用，停用后约不到，列表里还在。 */
    @Test
    void idleRoomCanBeSuspended() {
        sql.update("UPDATE prd_fulfillment_requirement SET resource_type='ROOM',skill_goods_no=NULL");
        business().run(context -> {
            var service = context.getBean(StoreResourceService.class);
            var room = service.createResource("E", "S", "A", new CreateStoreResourceReq("ROOM", "一号房", 1), "ROOM");
            var suspended = change(service, room, 1, "SUSPENDED");
            assertThat(service.resources("E", "S")).containsExactly(suspended);
            assertThatThrownBy(() -> book(context, null, "BOOK")).isInstanceOf(BizException.class);
            change(service, suspended, 1, "ACTIVE");
            assertThat(book(context, null, "BACK").status()).isEqualTo("CONFIRMED");
        });
    }

    // ------------------------------------------------------------------ 共用

    private static UpdateWeeklyScheduleReq forPerson(String personnelNo, long revision,
            UpdateWeeklyScheduleReq.Rule... rules) {
        return new UpdateWeeklyScheduleReq(personnelNo, null, revision, List.of(rules));
    }

    private static StoreResourceVO change(StoreResourceService service, StoreResourceVO room, int capacity,
            String status) {
        return service.updateResource("E", "S",
                new UpdateStoreResourceReq(room.resourceNo(), room.revision(), room.name(), capacity, status));
    }

    private MyAppointmentVO book(ApplicationContext context, String personnelNo, String key) {
        login(LoginUser.consumer("USR1", "customer"));
        var service = context.getBean(AppointmentService.class);
        var preview = service.previewMyAppointment("USR1", new PreviewMyAppointmentReq("S",
                List.of(new AppointmentItemReq("SKU", 1)), start, personnelNo));
        return service.createMyAppointment("USR1",
                new CreateMyAppointmentReq(preview.previewNo(), List.of(), null, CreateMyAppointmentReq.AT_STORE), key);
    }

    private void withoutSecondTechnician() {
        for (String table : List.of("rsv_schedule_rule", "rsv_resource"))
            sql.update("DELETE FROM " + table + " WHERE resource_no='R2'");
        sql.update("DELETE FROM rsv_personnel_skill WHERE personnel_no='P2'");
    }

    private static void conflicts(ThrowingCallable call) {
        fails(ErrorCode.CONFLICT, call);
    }

    private static void fails(ErrorCode code, ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                failure -> assertThat(failure.errorCode()).isEqualTo(code));
    }
}
