package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.dto.CompleteServiceStepReq;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.SchedulingReportQuery;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.AppointmentAccess;
import ai.neargo.shop.beauty.service.ServiceTaskWorkflowService;
import ai.neargo.shop.beauty.service.impl.SchedulingReportServiceImpl;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.personnel.PersonnelOperatorFactsPort;
import ai.neargo.shop.spi.user.MerchantOperatorAccessPort;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/**
 * 店主自己做技师（TDD-店主兼任技师绑定 AC3、AC4）：店主会话是登录人号，不是账号号。平台按会话认出技师的那一步是受控替身，
 * 真实的绑定与认人见宿主的 {@code OwnerTechnicianLinkFlowTest}、{@code OwnerTechnicianBeautyIT}。
 */
class OwnerTechnicianIT extends StoreSaleFixture {
    private static final String OWNER = "LOGIN-OWNER";

    /** 只认店主的会话，而且只在他绑了技师时。 */
    private PersonnelOperatorFactsPort.Observation observe(PersonnelOperatorFactsPort.Query query) {
        var access = query.access();
        assertThat(access.permission()).isEqualTo(BizPerms.SERVICE_TASK_SELF);
        boolean linked = linkedPersonnel != null && "USR".equals(access.subjectKind())
                && OWNER.equals(access.operatorNo());
        var at = Instant.parse("2026-01-01T00:00:00Z");
        return linked ? new PersonnelOperatorFactsPort.Observation(PersonnelOperatorFactsPort.LinkState.LINKED, at,
                new PersonnelOperatorFactsPort.OperatorPersonnelFact(linkedPersonnel, "AP", 1, 1, 1,
                        Instant.parse("2020-01-01T00:00:00Z"), null))
                : new PersonnelOperatorFactsPort.Observation(PersonnelOperatorFactsPort.LinkState.UNLINKED, at, null);
    }

    @Test
    void linkedOwnerStartsAndCompletesHisOwnTaskAndItCountsForHim() {
        business().withBean(PersonnelOperatorFactsPort.class, () -> this::observe).run(context -> {
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK");
            paid(context, booked.payment().storeOrderNo(), 1000);
            var opened = arrive(context, booked.appointmentNo());
            String order = opened.workOrderNo();
            String task = opened.taskNos().getFirst();
            var flow = context.getBean(ServiceTaskWorkflowService.class);
            login(LoginUser.merchantByUser(OWNER, "店主"));
            clockAt = start.toInstant().plusSeconds(60);

            linkedPersonnel = null;
            assertThatThrownBy(() -> flow.startTask("E", "S", OWNER, order, task, taskRevision(task), "K-UNLINKED"))
                    .isInstanceOfSatisfying(BizException.class,
                            failure -> assertThat(failure.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
            assertThat(taskStatus(task)).isEqualTo(BtyServiceTask.PENDING);

            linkedPersonnel = "P1";
            assertThat(flow.myTasks("E", "S", OWNER)).singleElement()
                    .satisfies(mine -> assertThat(mine.workOrderNo()).isEqualTo(order));
            flow.startTask("E", "S", OWNER, order, task, taskRevision(task), "K-START");
            assertThat(taskStatus(task)).isEqualTo(BtyServiceTask.IN_SERVICE);
            clockAt = start.toInstant().plusSeconds(1860);
            String step = sql.queryForObject("SELECT step_no FROM bty_service_step WHERE task_no=?", String.class, task);
            flow.completeStep("E", "S", OWNER, order, task,
                    new CompleteServiceStepReq(step, taskRevision(task).expectedTaskRevision(), Map.of()), "K-STEP");
            flow.completeTask("E", "S", OWNER, order, task, taskRevision(task), "K-DONE");

            assertThat(taskStatus(task)).isEqualTo(BtyServiceTask.DONE);
            var everything = new StaticListableBeanFactory(Map.of("access", (MerchantOperatorAccessPort) q -> true));
            var report = new SchedulingReportServiceImpl(context.getBean(BeautyMappers.AppointmentMapper.class),
                    context.getBean(BeautyMappers.ServiceParticipationMapper.class),
                    new AppointmentAccess(everything.getBeanProvider(MerchantOperatorAccessPort.class), null))
                    .scheduling("E", "S", OWNER, new SchedulingReportQuery(start.minusHours(1), start.plusHours(3)));
            assertThat(report.byPersonnel()).singleElement().satisfies(work -> {
                assertThat(work.personnelNo()).isEqualTo("P1");
                assertThat(work.services()).isOne();
                assertThat(work.seconds()).isEqualTo(1800);
            });
        });
    }
}
