package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.beauty.dto.CounterCustomerRef;
import ai.neargo.shop.beauty.dto.ServiceSubmissionVO;
import ai.neargo.shop.beauty.dto.SubmitServicesReq;
import ai.neargo.shop.beauty.dto.SubmitServicesReq.BenefitChoice;
import ai.neargo.shop.beauty.dto.SubmitServicesReq.SourceSelection;
import ai.neargo.shop.beauty.dto.WorkOrderVO;
import ai.neargo.shop.beauty.service.ServiceSubmissionService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Benefit;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;

/** 送审带活动和券（TDD-行业结账用活动和券 §2.4）：选择原样交给零售，金额由零售算。 */
class StoreSaleBenefitIT extends StoreSaleFixture {
    private static final BenefitChoice CHOICE = new BenefitChoice("EXPLICIT", List.of("A1"), "CP-1");

    private SubmitServicesReq request(WorkOrderVO root, BenefitChoice benefit, String... taskNos) {
        return new SubmitServicesReq(0, root.scopeRevision(),
                Arrays.stream(taskNos).map(task -> new SubmitServicesReq.TaskSelection(task, 0, 0)).toList(),
                List.of(), new SourceSelection(SourceSelection.STORE_SALE, null, null,
                        new CounterCustomerRef("USER", "M1", null, null), null, benefit));
    }

    private ServiceSubmissionVO submit(ApplicationContext context, WorkOrderVO root, BenefitChoice benefit,
            String key, String... taskNos) {
        return context.getBean(ServiceSubmissionService.class)
                .submitForWorkOrder("E", "S", "A", root.workOrderNo(), request(root, benefit, taskNos), key);
    }

    @Test
    void choiceReachesRetailUnchangedAndSurvivesReplay() {
        business().run(context -> {
            var root = open(context, 1, "OPEN");
            String task = root.taskNos().getFirst();
            var first = submit(context, root, CHOICE, "SALE", task);
            assertThat(creates).singleElement().satisfies(command -> {
                assertThat(command.benefit()).isEqualTo(new Benefit("EXPLICIT", List.of("A1"), "CP-1", null));
                assertThat(command.memberNo()).isEqualTo("M1");
                assertThat(command.discountMinor()).isZero();
            });
            assertThat(submit(context, root, CHOICE, "SALE", task).submissionNo()).isEqualTo(first.submissionNo());
            assertThat(creates).hasSize(1);
            // 同键换了券是另一件事
            assertThatThrownBy(() -> submit(context, root, new BenefitChoice(null, null, "CP-2"), "SALE", task))
                    .isInstanceOf(BizException.class);
        });
    }

    /** 名额没了、券用不上：这次送审被拒，没有绑定，换个选择能再送 */
    @Test
    void refusedChoiceCanBeSubmittedAgainWithoutIt() {
        business().run(context -> {
            var root = open(context, 1, "OPEN");
            String task = root.taskNos().getFirst();
            rejectWith = BizException.of(ErrorCode.COUPON_NOT_APPLICABLE);
            var refused = submit(context, root, CHOICE, "SALE", task);
            assertThat(refused.status()).isEqualTo("REJECTED");
            assertThat(refused.storeOrder()).isNull();
            assertThat(count("SELECT COUNT(*) FROM bty_trade_binding")).isZero();
            rejectWith = null;
            assertThat(resubmit(context, root.workOrderNo(), "SALE-2", List.of(task)).status()).isEqualTo("BOUND");
            assertThat(creates.getLast().benefit()).isNull();
        });
    }

    @Test
    void submissionsWithoutAChoiceSendNoBenefit() {
        business().run(context -> {
            var root = open(context, 1, "OPEN");
            var result = submit(context, root, "SALE", root.taskNos().getFirst());
            assertThat(creates.getFirst().benefit()).isNull();
            assertThat(result.storeOrder().discountMinor()).isNull();
            assertThat(sql.queryForObject("SELECT frozen_command FROM bty_service_submission"
                    + " WHERE action='STORE_SALE'", String.class)).doesNotContain("benefit");
        });
    }
}
