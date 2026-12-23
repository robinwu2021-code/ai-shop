package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.beauty.dto.CounterCustomerRef;
import ai.neargo.shop.beauty.dto.ServiceSubmissionVO;
import ai.neargo.shop.beauty.dto.SubmitServicesReq;
import ai.neargo.shop.beauty.dto.SubmitServicesReq.BenefitChoice;
import ai.neargo.shop.beauty.dto.SubmitServicesReq.Reprice;
import ai.neargo.shop.beauty.dto.SubmitServicesReq.SourceSelection;
import ai.neargo.shop.beauty.dto.WorkOrderVO;
import ai.neargo.shop.beauty.service.ServiceSubmissionService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Benefit;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;

/** 送审带活动和券（TDD-行业结账用活动和券 §2.4）：选择原样交给零售，金额由零售算。 */
class StoreSaleBenefitIT extends StoreSaleFixture {
    private static final BenefitChoice CHOICE = new BenefitChoice("EXPLICIT", List.of("A1"), "CP-1");

    private static final Reprice REPRICE = new Reprice("AMOUNT", 200L, null, "熟客");

    /** 门店打开「结账可用优惠与改价」 */
    @BeforeEach
    void open() {
        sql.update("UPDATE ind_store_policy SET capabilities='[\"CHECKOUT_BENEFIT\"]'");
    }

    private SubmitServicesReq request(WorkOrderVO root, BenefitChoice benefit, Reprice manual, Long expected,
            String... taskNos) {
        return new SubmitServicesReq(0, root.scopeRevision(),
                Arrays.stream(taskNos).map(task -> new SubmitServicesReq.TaskSelection(task, 0, 0)).toList(),
                List.of(), new SourceSelection(SourceSelection.STORE_SALE, null, null,
                        new CounterCustomerRef("USER", "M1", null, null), null, benefit, manual, expected));
    }

    private ServiceSubmissionVO submit(ApplicationContext context, WorkOrderVO root, BenefitChoice benefit,
            String key, String... taskNos) {
        return context.getBean(ServiceSubmissionService.class)
                .submitForWorkOrder("E", "S", "A", root.workOrderNo(), request(root, benefit, null, benefit == null ? null : 900L, taskNos), key);
    }

    @Test
    void choiceReachesRetailUnchangedAndSurvivesReplay() {
        business().run(context -> {
            var root = open(context, 1, "OPEN");
            String task = root.taskNos().getFirst();
            var first = submit(context, root, CHOICE, "SALE", task);
            assertThat(creates).singleElement().satisfies(command -> {
                assertThat(command.benefit()).isEqualTo(new Benefit("EXPLICIT", List.of("A1"), "CP-1", 900L));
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

    private static void assertCode(ErrorCode code, org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    /** 试算与建单给零售的行和选择是同一份；试算不留下任何东西 */
    @Test
    void quoteAsksRetailAndWritesNothing() {
        repriceAllowed = true;
        business().run(context -> {
            var service = context.getBean(ServiceSubmissionService.class);
            var root = open(context, 1, "OPEN");
            String task = root.taskNos().getFirst();
            int before = count("SELECT COUNT(*) FROM bty_service_submission");
            var quote = service.quoteForWorkOrder("E", "S", "A", root.workOrderNo(),
                    request(root, CHOICE, REPRICE, null, task));
            assertThat(quote.goodsMinor()).isEqualTo(1000);
            assertThat(quote.totalMinor()).isEqualTo(700);
            assertThat(quote.benefitEnabled()).isTrue();
            assertThat(quote.discounts()).extracting("kind").containsExactly("ACTIVITY", "MANUAL");
            assertThat(count("SELECT COUNT(*) FROM bty_service_submission")).isEqualTo(before);
            assertThat(creates).isEmpty();
            assertThat(audits).noneMatch(line -> line.startsWith("BEAUTY_CHECKOUT_REPRICE"));

            service.submitForWorkOrder("E", "S", "A", root.workOrderNo(),
                    request(root, CHOICE, REPRICE, quote.totalMinor(), task), "SALE");
            assertThat(creates).singleElement().satisfies(command -> {
                assertThat(command.benefit().expectedTotalMinor()).isEqualTo(700);
                assertThat(command.benefit().manual()).isEqualTo(quotes.getFirst().benefit().manual());
                assertThat(command.lines()).extracting("skuNo", "quantity", "amountMinor").isEqualTo(
                        quotes.getFirst().lines().stream().map(line -> org.assertj.core.groups.Tuple.tuple(
                                line.skuNo(), line.quantity(), line.amountMinor())).toList());
            });
            assertThat(audits).filteredOn(line -> line.startsWith("BEAUTY_CHECKOUT_REPRICE"))
                    .singleElement().asString().contains("熟客").endsWith("|!");
        });
    }

    /** 没开、没权限、没带应收、工单版本旧了，都拒绝，也不建单 */
    @Test
    void refusalsHappenBeforeAnythingIsWritten() {
        business().run(context -> {
            var service = context.getBean(ServiceSubmissionService.class);
            var root = open(context, 1, "OPEN");
            String task = root.taskNos().getFirst(), order = root.workOrderNo();
            assertCode(ErrorCode.BIZ_ROLE_FORBIDDEN, () -> service.submitForWorkOrder("E", "S", "A", order,
                    request(root, null, REPRICE, 800L, task), "R1"));
            assertCode(ErrorCode.BIZ_ROLE_FORBIDDEN, () -> service.quoteForWorkOrder("E", "S", "A", order,
                    request(root, null, REPRICE, null, task)));
            assertCode(ErrorCode.BAD_REQUEST, () -> service.submitForWorkOrder("E", "S", "A", order,
                    request(root, CHOICE, null, null, task), "R2"));
            var stale = new SubmitServicesReq(9, root.scopeRevision(), request(root, null, null, null, task).tasks(), List.of(),
                    request(root, null, null, null, task).source());
            assertCode(ErrorCode.CONFLICT, () -> service.quoteForWorkOrder("E", "S", "A", order, stale));
            sql.update("UPDATE ind_store_policy SET capabilities=NULL");
            assertCode(ErrorCode.CHECKOUT_UNSUPPORTED_SELECTION, () -> submit(context, root, CHOICE, "R3", task));
            assertThat(service.quoteForWorkOrder("E", "S", "A", order, request(root, null, null, null, task))
                    .benefitEnabled()).isFalse();
            assertThat(creates).isEmpty();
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
