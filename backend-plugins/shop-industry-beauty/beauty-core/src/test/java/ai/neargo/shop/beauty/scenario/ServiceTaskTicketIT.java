package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.dto.AppointmentItemReq;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.PreviewMyAppointmentReq;
import ai.neargo.shop.beauty.dto.PrintServiceTaskTicketReq;
import ai.neargo.shop.beauty.dto.ReprintServiceTaskTicketReq;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.policy.ServiceExecutionAccess;
import ai.neargo.shop.beauty.service.AppointmentService;
import ai.neargo.shop.beauty.service.ServiceTaskTicketService;
import ai.neargo.shop.beauty.service.impl.AppointmentPersistence;
import ai.neargo.shop.beauty.service.impl.ServiceTaskTicketServiceImpl;
import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.print.api.PrintActor;
import ai.neargo.shop.print.api.PrintTicketService;
import ai.neargo.shop.print.api.dto.PrintTicketDtos.LocalPrintReportReq;
import ai.neargo.shop.print.api.dto.PrintTicketDtos.LocalPrintReportVO;
import ai.neargo.shop.print.api.dto.PrintTicketDtos.PrintTicketReq;
import ai.neargo.shop.print.api.dto.PrintTicketDtos.ReprintTicketReq;
import ai.neargo.shop.print.api.dto.PrintTicketDtos.TicketVO;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;

/** 技师看、印自己的任务单（TDD-美业核心流程补齐-第三批 AC12；真实 MySQL 与派工，打印中心是记账的替身）。 */
class ServiceTaskTicketIT extends StoreSaleFixture {
    private final List<String> printed = new ArrayList<>();

    /** 打印中心：这张服务单每一项一张，不分谁做。 */
    private final PrintTicketService center = new PrintTicketService() {
        @Override
        public List<TicketVO> list(String sourceNo, String scene, PrintActor actor) {
            assertThat(actor.dataScopes()).containsExactly("SOURCE_ORDER_READ");
            return sql.queryForList("SELECT task_no FROM bty_service_task WHERE work_order_no=?", String.class,
                    sourceNo).stream().map(no -> ticket(scene, no)).toList();
        }

        @Override
        public TicketVO print(PrintTicketReq request, PrintActor actor) {
            printed.add("PRINT|" + actor.actorNo() + "|" + request.scene() + "|" + request.factNo());
            return ticket(request.scene(), request.factNo().substring(2));
        }

        @Override
        public TicketVO reprint(ReprintTicketReq request, PrintActor actor) {
            printed.add("REPRINT|" + actor.idempotencyKey() + "|" + request.reason() + "|" + request.factNo());
            return ticket(request.scene(), request.factNo().substring(2));
        }

        @Override
        public LocalPrintReportVO reportLocalPrint(LocalPrintReportReq request, PrintActor actor) {
            throw new AssertionError("reportLocalPrint");
        }
    };

    private static TicketVO ticket(String scene, String taskNo) {
        return new TicketVO(scene, "SERVICE_TASK", "F-" + taskNo, Instant.EPOCH, null, null, null, List.of(), taskNo);
    }

    private ServiceTaskTicketService tickets(ApplicationContext context) {
        return new ServiceTaskTicketServiceImpl(context.getBean(AppointmentPersistence.class),
                context.getBean(ServiceExecutionAccess.class), context.getBean(BeautyMappers.ServiceTaskMapper.class),
                center);
    }

    private static void refused(ErrorCode code, ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                failure -> assertThat(failure.errorCode()).isEqualTo(code));
    }

    /** 两项各派给一个人：每人只看得到、印得了自己那一张；没关联技师的帐号都不行。 */
    @Test
    void technicianSeesAndPrintsOnlyOwnTicket() {
        withTechnician().run(context -> {
            login(LoginUser.consumer("USR1", "customer"));
            var appointments = context.getBean(AppointmentService.class);
            var preview = appointments.previewMyAppointment("USR1", new PreviewMyAppointmentReq("S",
                    List.of(new AppointmentItemReq("SKU", 1, "P1"), new AppointmentItemReq("SKU", 1, "P2")), start,
                    null));
            String booked = appointments.createMyAppointment("USR1", new CreateMyAppointmentReq(preview.previewNo(),
                    List.of(), null), "TWO").appointmentNo();
            String order = arrive(context, booked).workOrderNo();
            String mine = taskAt(1);
            String other = taskAt(2);
            var tickets = tickets(context);

            assertThat(tickets.list("E", "S", "A", order)).extracting(TicketVO::serviceTaskNo).containsExactly(mine);
            tickets.print("E", "S", "A", new PrintServiceTaskTicketReq(order, mine));
            tickets.reprint("E", "S", "A", new ReprintServiceTaskTicketReq(order, mine, "卡紙"), "K1");
            refused(ErrorCode.NOT_FOUND,
                    () -> tickets.print("E", "S", "A", new PrintServiceTaskTicketReq(order, other)));
            refused(ErrorCode.NOT_FOUND, () -> tickets.reprint("E", "S", "A",
                    new ReprintServiceTaskTicketReq(order, other, "卡紙"), "K2"));
            assertThat(printed).containsExactly("PRINT|A|SERVICE_START|F-" + mine, "REPRINT|K1|卡紙|F-" + mine);

            linkedPersonnel = "P2";
            assertThat(tickets.list("E", "S", "A", order)).extracting(TicketVO::serviceTaskNo).containsExactly(other);
            linkedPersonnel = null;
            for (ThrowingCallable call : List.<ThrowingCallable>of(() -> tickets.list("E", "S", "A", order),
                    () -> tickets.print("E", "S", "A", new PrintServiceTaskTicketReq(order, mine)))) {
                assertThatThrownBy(call).isInstanceOfSatisfying(BizDetailedException.class, failure -> {
                    assertThat(failure.errorCode()).isEqualTo(ErrorCode.FORBIDDEN);
                    assertThat(failure.details()).isEqualTo(Map.of("reason", BeautyReasons.ACCOUNT_NOT_LINKED));
                });
            }
            assertThat(printed).hasSize(2);
        });
    }
}
