package ai.neargo.shop.beauty.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.beauty.dto.AppointmentItemReq;
import ai.neargo.shop.beauty.dto.AppointmentPaymentVO;
import ai.neargo.shop.beauty.dto.CreateAppointmentReq;
import ai.neargo.shop.beauty.dto.PreviewAppointmentReq;
import ai.neargo.shop.beauty.dto.ServiceAftersaleVO;
import ai.neargo.shop.beauty.entity.BtyServiceAftersale;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort;
import ai.neargo.shop.spi.trade.IndustryTerminalRefundPort;
import ai.neargo.shop.beauty.service.impl.ServiceAftersaleServiceImpl.Sale;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 售后的额度与金额可见范围，不连库（TDD-美业业绩归属与售后不再处理、TDD-美业关键动作审计与金额权限）。 */
class ServiceAftersaleRulesTest {
    private static BtyServiceAftersale row(String status, int attempt, long refunded) {
        var row = new BtyServiceAftersale();
        row.setAftersaleNo("R1");
        row.setVersion(1L);
        row.setCreatedBy("A");
        row.setStatus(status);
        row.setRefundAttempt(attempt);
        row.setAppliedAmount(1000L);
        row.setRefundAmount(1000L);
        row.setRefundedAmount(refunded);
        return row;
    }

    /** 按份退没退成，零售的行上已经记成退了：额度按真退掉的算，不看行上剩多少。 */
    @Test
    void failedRefundLeavesWhatWasNotReallyRefunded() {
        var sale = new Sale("SO1", 1, "TWD", 1000, 0, 1600);
        assertThat(sale.left(List.of())).isZero();
        assertThat(sale.left(List.of(row(BtyServiceAftersale.REFUND_FAILED, 1, 600)))).isEqualTo(400);
        assertThat(sale.left(List.of(row(BtyServiceAftersale.CLOSED, 2, 0)))).isEqualTo(1000);
    }

    /** 没批的（没向零售退过）不算没退成的，还是看行上剩多少。 */
    @Test
    void rejectedApplicationDoesNotLoosenTheLimit() {
        assertThat(new Sale("SO1", 1, "TWD", 1000, 300, 2000)
                .left(List.of(row(BtyServiceAftersale.CLOSED, 0, 0)))).isEqualTo(300);
    }

    /** 整张单剩下的始终是上限。 */
    @Test
    void orderBalanceStillCaps() {
        assertThat(new Sale("SO1", 1, "TWD", 1000, 0, 200)
                .left(List.of(row(BtyServiceAftersale.CLOSED, 1, 0)))).isEqualTo(200);
    }

    @Test
    void amountsAreShownToThoseWhoMaySeeThemAndToTheApplicant() {
        assertThat(view("B", false)).satisfies(hidden -> {
            assertThat(hidden.appliedMinor()).isNull();
            assertThat(hidden.refundMinor()).isNull();
            assertThat(hidden.refundedMinor()).isNull();
            assertThat(hidden.refundLegs()).isEmpty();
            assertThat(hidden.status()).isEqualTo(BtyServiceAftersale.REFUNDED);
        });
        for (var shown : List.of(view("B", true), view("A", false))) {
            assertThat(shown.appliedMinor()).isEqualTo(1000);
            assertThat(shown.refundLegs()).hasSize(1);
        }
    }

    private static ServiceAftersaleVO view(String actor, boolean money) {
        var task = new BtyServiceTask();
        task.setSkuNo("SKU");
        task.setQty(BigDecimal.ONE);
        task.setDoneQty(BigDecimal.ONE);
        return ServiceAftersaleServiceImpl.view(row(BtyServiceAftersale.REFUNDED, 1, 1000), task, actor, false, money,
                List.of(), null, List.of(new ServiceAftersaleVO.RefundLeg("CASH", "CASH", 1000, "SUCCEEDED",
                        null, null, null)), null);
    }

    /** TDD-美业核心流程补齐-第三批 AC1–AC3：刷卡的各认各的申请，现金没有申请号，还没建成申请的留空。 */
    @Test
    void cardRefundsCarryTheAttemptOfTheirOwnPayment() {
        var legs = ServiceAftersaleServiceImpl.legs(List.of(
                new IndustryOrderRefundPort.Leg("CARD", "CARD", "PAY1", 300, "TERMINAL_REQUIRED", null),
                new IndustryOrderRefundPort.Leg("CARD", "CARD", "PAY2", 400, "PROCESSING", null),
                new IndustryOrderRefundPort.Leg("CARD", "CARD", "PAY3", 100, "TERMINAL_REQUIRED", null),
                new IndustryOrderRefundPort.Leg("CASH", "CASH", null, 200, "CASH_TO_RETURN", null)), List.of(
                new IndustryTerminalRefundPort.Attempt("PAY2", "RA2", IndustryTerminalRefundPort.PROCESSING),
                new IndustryTerminalRefundPort.Attempt("PAY1", "RA1", IndustryTerminalRefundPort.PREPARED)));
        assertThat(legs).extracting(ServiceAftersaleVO.RefundLeg::refundAttemptNo)
                .containsExactly("RA1", "RA2", null, null);
        assertThat(legs).extracting(ServiceAftersaleVO.RefundLeg::attemptStatus)
                .containsExactly("PREPARED", "PROCESSING", null, null);
        assertThat(legs).extracting(ServiceAftersaleVO.RefundLeg::payOrderNo)
                .containsExactly("PAY1", "PAY2", "PAY3", null);
        assertThat(new tools.jackson.databind.ObjectMapper().writeValueAsString(legs.getLast()))
                .doesNotContain("refundAttemptNo", "attemptStatus", "payOrderNo");
    }

    @Test
    void appointmentPaymentKeepsOnlyTheState() {
        assertThat(new AppointmentPaymentVO("SO1", "PAID", "TWD", 1000L, 1000L).withoutAmounts())
                .isEqualTo(new AppointmentPaymentVO("SO1", "PAID", "TWD", null, null));
    }

    /** TDD-美业核心流程补齐-第二批 AC17：不是补做的预约请求里没有新键，旧请求重放的摘要不变。 */
    @Test
    void ordinaryAppointmentRequestsKeepTheirReplayHash() {
        var json = new tools.jackson.databind.ObjectMapper();
        assertThat(json.writeValueAsString(new CreateAppointmentReq("P", null, List.of(), null)))
                .doesNotContain("aftersaleNo");
        assertThat(json.writeValueAsString(new PreviewAppointmentReq("S", null,
                List.of(new AppointmentItemReq("SKU", 1)), List.of(), OffsetDateTime.parse("2026-12-23T10:00:00Z"),
                null, "P1", null))).doesNotContain("aftersaleNo");
        // 第三批 AC10：没按项标顾客指定的，项目里也没有新键
        assertThat(json.writeValueAsString(new AppointmentItemReq("SKU", 1))).isEqualTo("{\"skuNo\":\"SKU\",\"qty\":1}");
        assertThat(json.readValue("{\"skuNo\":\"SKU\",\"qty\":1,\"requestedPersonnelNo\":\"P1\"}",
                AppointmentItemReq.class)).isEqualTo(new AppointmentItemReq("SKU", 1, "P1"));
    }
}
