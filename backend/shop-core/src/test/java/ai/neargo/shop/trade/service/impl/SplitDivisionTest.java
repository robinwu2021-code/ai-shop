package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.CashStepsFixture;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.trade.service.StoreOrderSplitService.CreateCmd;
import ai.neargo.shop.trade.service.StoreOrderSplitService.LineRef;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 分账每份多少钱（TDD-餐饮分账收款 §2）：合计正好、台币整元、零头归属固定、有钱的行不许漏。 */
class SplitDivisionTest {
    private static final CashSteps STEPS = CashStepsFixture.taiwan();

    private static final List<SplitDivision.Line> DISHES = List.of(new SplitDivision.Line(1, 30000),
            new SplitDivision.Line(1, 20000), new SplitDivision.Line(1, 5000));

    @Test
    void byPersonGivesTheRemainderToTheFirstShares() {
        assertThat(even(100000, 3, "TWD")).containsExactly(33400L, 33300L, 33300L);
        assertThat(even(1000, 3, "CNY")).containsExactly(334L, 333L, 333L);
    }

    @Test
    void anAmountBelowOneStepGoesToTheFirstShare() {
        assertThat(even(100050, 2, "TWD")).containsExactly(50050L, 50000L);
    }

    @Test
    void byLineSpreadsTheServiceChargeByTheDishAmounts() {
        // 菜 300 与 200，服务费 50：3:2 摊成 30 与 20
        assertThat(byLine(55000, "TWD", DISHES, List.of(refs(1, 1), refs(2, 1)), List.of(3)))
                .containsExactly(33000L, 22000L);
    }

    @Test
    void byLineSpreadsTheOrderDiscountAndAlwaysSumsToTheDue() {
        // 整单再减 50.01：应付 499.99，按 3:2 摊，分毫不差
        var dues = byLine(49999, "CNY", DISHES, List.of(refs(1, 1), refs(2, 1)), List.of(3));
        assertThat(dues).containsExactly(29999L, 20000L);
        assertThat(dues.stream().mapToLong(Long::longValue).sum()).isEqualTo(49999);
    }

    @Test
    void equalRemaindersGoToTheEarlierShare() {
        var lines = List.of(new SplitDivision.Line(3, 1000));
        assertThat(byLine(1000, "CNY", lines, List.of(refs(1, 1), refs(1, 1), refs(1, 1)), List.of()))
                .containsExactly(334L, 333L, 333L);
    }

    @Test
    void oneLineCanBeSharedByQuantity() {
        var lines = List.of(new SplitDivision.Line(4, 40000), new SplitDivision.Line(1, 10000));
        assertThat(byLine(50000, "TWD", lines, List.of(refs(1, 3), List.of(new LineRef(1, 1), new LineRef(2, 1))),
                List.of())).containsExactly(30000L, 20000L);
    }

    @Test
    void everyPaidLineMustBeAssignedExactly() {
        reject(DISHES, List.of(refs(1, 1), refs(2, 1)), List.of());           // 服务费没说怎么摊
        reject(DISHES, List.of(refs(1, 1), refs(1, 1)), List.of(2, 3));       // 一份菜给了两个人
        reject(DISHES, List.of(refs(1, 1), refs(3, 1)), List.of(2, 3));       // 既归人又分摊
        reject(DISHES, List.of(refs(1, 1), refs(9, 1)), List.of(2, 3));       // 没有这一行
        reject(DISHES, List.of(refs(1, 1), List.of()), List.of(2, 3));        // 有一份没有菜
    }

    @Test
    void aFreeLineMayBeLeftOutButAShareMustOweSomething() {
        var lines = List.of(new SplitDivision.Line(1, 10000), new SplitDivision.Line(1, 10000),
                new SplitDivision.Line(1, 0));
        assertThat(byLine(20000, "TWD", lines, List.of(refs(1, 1), refs(2, 1)), List.of()))
                .containsExactly(10000L, 10000L);
        reject(lines, List.of(List.of(new LineRef(1, 1), new LineRef(2, 1)), refs(3, 1)), List.of());
    }

    @Test
    void byAmountOnlyAcceptsWhatTheCurrencyCanCollect() {
        var cmd = new CreateCmd("SO", "BY_AMOUNT", null, List.of(33350L, 66650L), "x");
        assertThatThrownBy(() -> SplitDivision.divide(cmd, 100000, STEPS.of("TWD"), List.of()))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
        assertThat(SplitDivision.divide(cmd, 100000, STEPS.of("CNY"), List.of())).containsExactly(33350L, 66650L);
    }

    private static List<Long> even(long total, int persons, String currency) {
        return SplitDivision.divide(new CreateCmd("SO", "BY_PERSON", persons, null, "x"), total, STEPS.of(currency), List.of());
    }

    private static List<Long> byLine(long total, String currency, List<SplitDivision.Line> lines,
            List<List<LineRef>> shares, List<Integer> prorated) {
        return SplitDivision.divide(new CreateCmd("SO", "BY_LINE", null, null, shares, prorated, "x"), total, STEPS.of(currency),
                lines);
    }

    private static void reject(List<SplitDivision.Line> lines, List<List<LineRef>> shares, List<Integer> prorated) {
        assertThatThrownBy(() -> byLine(20000, "TWD", lines, shares, prorated))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
    }

    private static List<LineRef> refs(int lineNo, int quantity) {
        return List.of(new LineRef(lineNo, quantity));
    }
}
