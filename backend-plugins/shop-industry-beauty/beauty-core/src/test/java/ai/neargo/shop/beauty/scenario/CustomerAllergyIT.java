package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.dto.AssignServiceTaskReq;
import ai.neargo.shop.beauty.dto.CloseWorkOrderReq;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.CustomerAllergyVO;
import ai.neargo.shop.beauty.dto.DeleteCustomerAllergyReq;
import ai.neargo.shop.beauty.dto.SaveCustomerAllergyReq;
import ai.neargo.shop.beauty.dto.WorkOrderVO;
import ai.neargo.shop.beauty.service.CustomerAllergyService;
import ai.neargo.shop.beauty.service.ServiceTaskWorkflowService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

/** 顾客的过敏提醒（TDD-美业过敏提醒 AC1–AC5、AC7–AC10；真实 MySQL）。会员 M1 的账号是 USR1，预约的顾客也是他。 */
class CustomerAllergyIT extends StoreSaleFixture {
    private static final String TEXT = "對染髮劑過敏-ZQX";

    private ApplicationContextRunner store() {
        return withTechnician().withPropertyValues(
                "shop.member.guest.credential-key=AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=");
    }

    private static CustomerAllergyService allergies(ApplicationContext context) {
        return context.getBean(CustomerAllergyService.class);
    }

    private void staff() {
        login(LoginUser.merchant("A", "operator"));
    }

    private CustomerAllergyVO of(ApplicationContext context, String appointmentNo) {
        return allergies(context).get("E", "S", "A", appointmentNo, null);
    }

    private CustomerAllergyVO member(ApplicationContext context) {
        return allergies(context).get("E", "S", "A", null, "M1");
    }

    private static SaveCustomerAllergyReq appointment(String no, String text, long revision) {
        return new SaveCustomerAllergyReq(no, null, null, null, text, revision, true);
    }

    private static SaveCustomerAllergyReq task(WorkOrderVO order, String task, String text, long revision) {
        return new SaveCustomerAllergyReq(null, null, order.workOrderNo(), task, text, revision, true);
    }

    private CustomerAllergyVO save(ApplicationContext context, SaveCustomerAllergyReq req) {
        return allergies(context).save("E", "S", "A", req);
    }

    private CustomerAllergyVO mine(ApplicationContext context) {
        return context.getBean(ServiceTaskWorkflowService.class).myTasks("E", "S", "A").getFirst().allergy();
    }

    private String booked(ApplicationContext context) {
        String no = book(context, 1, CreateMyAppointmentReq.AT_STORE, "BOOK").appointmentNo();
        staff();
        return no;
    }

    /** 付过钱、到了店、开了单。 */
    private WorkOrderVO opened(ApplicationContext context) {
        var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK");
        paid(context, booked.payment().storeOrderNo(), 1000);
        var order = arrive(context, booked.appointmentNo());
        staff();
        return order;
    }

    private static void refused(ErrorCode code, ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                failure -> assertThat(failure.errorCode()).isEqualTo(code));
    }

    /** AC1、AC9、AC10：一位顾客一行，版本不对不许盖掉；删掉之后库里没有这一行。 */
    @Test
    void oneRowPerCustomerWithRevisions() {
        store().run(context -> {
            String no = booked(context);
            assertThat(of(context, no).state()).isEqualTo(CustomerAllergyVO.NONE);
            var first = save(context, appointment(no, TEXT, 0));
            assertThat(first.state()).isEqualTo(CustomerAllergyVO.RECORDED);
            assertThat(first.revision()).isEqualTo(1);
            assertThat(first.updatedByName()).isEqualTo("王店長");
            assertThat(member(context)).isEqualTo(of(context, no));
            assertThat(member(context).text()).isEqualTo(TEXT);

            refused(ErrorCode.CONFLICT, () -> save(context, appointment(no, "另一段", 0)));
            var second = save(context, appointment(no, "敏".repeat(200), 1));
            assertThat(second.revision()).isEqualTo(2);
            refused(ErrorCode.CONFLICT, () -> save(context, appointment(no, "另一段", 1)));
            assertThat(count("SELECT COUNT(*) FROM bty_customer_allergy")).isOne();
            assertThat(sql.queryForMap("SELECT * FROM bty_customer_allergy").toString()).doesNotContain("敏敏");

            refused(ErrorCode.CONFLICT, () -> allergies(context).delete("E", "S", "A",
                    new DeleteCustomerAllergyReq(no, null, 1L)));
            assertThat(allergies(context).delete("E", "S", "A", new DeleteCustomerAllergyReq(null, "M1", 2L)).state())
                    .isEqualTo(CustomerAllergyVO.NONE);
            assertThat(count("SELECT COUNT(*) FROM bty_customer_allergy")).isZero();
            assertThat(of(context, no).state()).isEqualTo(CustomerAllergyVO.NONE);
            refused(ErrorCode.CONFLICT, () -> allergies(context).delete("E", "S", "A",
                    new DeleteCustomerAllergyReq(null, "M1", 2L)));
            assertThat(audits).containsSubsequence("BEAUTY_ALLERGY_SAVE|" + no + "|改過敏提醒",
                    "BEAUTY_ALLERGY_DELETE|M1|刪除過敏提醒");
        });
    }

    /** AC2、AC4、AC7：只看得到预约的人能看不能改，关单、取消后看不到；别家店的单当作不存在。 */
    @Test
    void whoSeesAndWhoEdits() {
        store().run(context -> {
            String no = booked(context);
            save(context, appointment(no, TEXT, 0));
            customerAllowed = false;
            assertThat(of(context, no)).satisfies(seen -> {
                assertThat(seen.text()).isEqualTo(TEXT);
                assertThat(seen.canEdit()).isFalse();
                assertThat(seen.canDelete()).isFalse();
            });
            refused(ErrorCode.FORBIDDEN, () -> member(context));
            refused(ErrorCode.FORBIDDEN, () -> save(context, appointment(no, "改", 1)));
            refused(ErrorCode.FORBIDDEN, () -> allergies(context).delete("E", "S", "A",
                    new DeleteCustomerAllergyReq(no, null, 1L)));
            for (String ended : List.of("COMPLETED", "CANCELLED", "NO_SHOW")) {
                sql.update("UPDATE bty_appointment SET status=?", ended);
                refused(ErrorCode.FORBIDDEN, () -> of(context, no));
            }
            customerAllowed = true;
            assertThat(of(context, no).canDelete()).isTrue();
            sql.update("UPDATE bty_appointment SET store_no='S2'");
            refused(ErrorCode.NOT_FOUND, () -> of(context, no));
            refused(ErrorCode.NOT_FOUND, () -> save(context, appointment(no, "改", 1)));
            refused(ErrorCode.BAD_REQUEST, () -> allergies(context).get("E", "S", "A", no, "M1"));
            allowed = false;
            refused(ErrorCode.FORBIDDEN, () -> of(context, no));
        });
    }

    /** AC5：没登记的顾客、没有账号的会员存不了；登记过的散客存在自己名下。 */
    @Test
    void unregisteredIsNotTheSameAsNone() {
        store().run(context -> {
            String no = booked(context);
            sql.update("UPDATE bty_appointment SET customer_ref=NULL,guest_ref='BTG1'");
            assertThat(of(context, no).state()).isEqualTo(CustomerAllergyVO.UNREGISTERED);
            assertThat(of(context, no).canEdit()).isFalse();
            refused(ErrorCode.CONFLICT, () -> save(context, appointment(no, TEXT, 0)));
            assertThat(allergies(context).get("E", "S", "A", null, FOREIGN_MEMBER).state())
                    .isEqualTo(CustomerAllergyVO.UNREGISTERED);

            guest("GUE1");
            sql.update("UPDATE bty_appointment SET guest_ref='GUE1'");
            save(context, appointment(no, TEXT, 0));
            assertThat(of(context, no).text()).isEqualTo(TEXT);
            assertThat(member(context).state()).isEqualTo(CustomerAllergyVO.NONE);
            // 退回旧包期间认领的，提醒还在散客号下：照样看得到，下次保存归到账号
            claimed("GUE1", "USR1");
            assertThat(of(context, no).text()).isEqualTo(TEXT);
            refused(ErrorCode.CONFLICT, () -> save(context, appointment(no, "改過", 7)));
            save(context, appointment(no, "改過", 2));
            assertThat(member(context).text()).isEqualTo("改過");
            assertThat(count("SELECT COUNT(*) FROM bty_customer_allergy")).isOne();
        });
    }

    /** AC3、AC4：技师只看得到、改得了手上没做完的那一项；换走、做完就没有；密文坏了清单照常打开。 */
    @Test
    void technicianSeesOnlyTheTaskInHand() {
        store().run(context -> {
            var order = opened(context);
            String task = taskAt(1);
            allowed = false;
            assertThat(mine(context).state()).isEqualTo(CustomerAllergyVO.NONE);
            assertThat(mine(context).canEdit()).isTrue();
            assertThat(save(context, task(order, task, TEXT, 0)).canDelete()).isFalse();
            assertThat(mine(context).text()).isEqualTo(TEXT);
            assertThat(mine(context).canDelete()).isFalse();
            startAt(context, order.workOrderNo(), task, 1);

            context.getBean(ServiceTaskWorkflowService.class).assignTask("E", "S", "A", order.workOrderNo(), task,
                    new AssignServiceTaskReq(taskRevision(task).expectedTaskRevision(), "P1", "P2", "換手"), "K");
            assertThat(context.getBean(ServiceTaskWorkflowService.class).myTasks("E", "S", "A")).isEmpty();
            refused(ErrorCode.FORBIDDEN, () -> save(context, task(order, task, "改", 1)));
            linkedPersonnel = "P2";
            assertThat(mine(context).text()).isEqualTo(TEXT);
            save(context, task(order, task, "接手的人改過", 1));

            sql.update("UPDATE bty_customer_allergy SET content_cipher='v1.broken'");
            assertThat(mine(context)).satisfies(broken -> {
                assertThat(broken.state()).isEqualTo(CustomerAllergyVO.UNAVAILABLE);
                assertThat(broken.canEdit()).isFalse();
            });
            finishAt(context, order.workOrderNo(), task, 16);
            refused(ErrorCode.FORBIDDEN, () -> save(context, task(order, task, "改", 2)));
        });
    }

    /** AC8：从预约到关单走一遍，除了那一行密文，行业库与审计里都找不到内容。 */
    @Test
    void theTextIsNowhereElse() {
        store().run(context -> {
            var order = opened(context);
            save(context, task(order, taskAt(1), TEXT, 0));
            startAt(context, order.workOrderNo(), taskAt(1), 1);
            finishAt(context, order.workOrderNo(), taskAt(1), 16);
            context.getBean(ServiceTaskWorkflowService.class).closeWorkOrder("E", "S", "A", order.workOrderNo(),
                    new CloseWorkOrderReq(workOrderRevision(order)), "K-CLOSE");
            assertThat(member(context).text()).isEqualTo(TEXT);
            var industry = new JdbcTemplate(database.industryHandle());
            for (String table : industry.queryForList("SHOW TABLES", String.class)) {
                assertThat(industry.queryForList("SELECT * FROM " + table).toString()).as(table).doesNotContain("ZQX");
            }
            assertThat(audits.toString()).contains("BEAUTY_ALLERGY_SAVE").doesNotContain("ZQX");
            assertThat(member(context).toString() + task(order, "T", TEXT, 0)).doesNotContain("ZQX");
        });
    }
}
