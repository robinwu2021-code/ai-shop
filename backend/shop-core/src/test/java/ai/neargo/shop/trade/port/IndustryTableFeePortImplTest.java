package ai.neargo.shop.trade.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.CashStepsFixture;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.pricing.TaxClass;
import ai.neargo.shop.spi.trade.IndustryTableFeePort.Fee;
import ai.neargo.shop.spi.trade.IndustryTableFeePort.FeeResult;
import ai.neargo.shop.spi.trade.IndustryTableFeePort.Line;
import ai.neargo.shop.spi.trade.IndustryTableFeePort.Query;
import ai.neargo.shop.spi.trade.IndustryTableFeePort.Quote;
import ai.neargo.shop.spi.trade.PricingFeeFacts.Definition;
import ai.neargo.shop.spi.trade.PricingFeeFacts.Kind;
import ai.neargo.shop.spi.trade.PricingFeeFacts.Method;
import ai.neargo.shop.spi.trade.PricingFeeFacts.Rule;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import ai.neargo.shop.trade.service.PricingFeeRuleService;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 整桌附加费（零售-整桌附加费只读接口 §3–§5、§8）。金额单位是分，台币收整元。 */
class IndustryTableFeePortImplTest {
    private static final Scope SCOPE = new Scope("MAIN", "E1", "S1");
    private static final List<Line> TWO_DISHES = List.of(new Line("L1", 10_000, null), new Line("L2", 10_000, null));

    private final PricingFeeRuleService rules = mock(PricingFeeRuleService.class);
    private final IndustryTableFeePortImpl port = new IndustryTableFeePortImpl(rules, CashStepsFixture.taiwan());

    @BeforeEach
    void rules() {
        when(rules.get(any(), any())).thenThrow(BizException.of(ErrorCode.NOT_FOUND));
        rule("FIXED", "ACTIVE", Kind.SERVICE, Method.FIXED, "TABLE", 3_000, null, TaxClass.STANDARD);
        rule("RATE", "ACTIVE", Kind.SERVICE, Method.PERCENT, "TABLE", 0, 1_000, TaxClass.STANDARD);
        rule("TEA", "ACTIVE", Kind.TEA, Method.PER_QUANTITY, "PERSON", 2_000, null, TaxClass.EXEMPT);
        rule("MIN", "ACTIVE", Kind.MINIMUM, Method.MINIMUM, "TABLE", 50_000, null, TaxClass.STANDARD);
        rule("OFF", "DISABLED", Kind.SERVICE, Method.FIXED, "TABLE", 9_900, null, TaxClass.STANDARD);
        rule("PACK", "ACTIVE", Kind.PACKAGING, Method.PER_QUANTITY, "PIECE", 500, null, TaxClass.STANDARD);
    }

    @Test
    void eachMethodIsChargedOnceForTheWholeTable() {
        var quote = quote(TWO_DISHES, fee("FIXED", Kind.SERVICE), fee("RATE", Kind.SERVICE), tea(4),
                fee("MIN", Kind.MINIMUM));
        assertThat(quote.fees()).extracting(FeeResult::amountMinor).containsExactly(3_000L, 2_000L, 8_000L, 30_000L);
        assertThat(quote.totalMinor()).isEqualTo(43_000);
        assertThat(quote.fees().get(2)).isEqualTo(new FeeResult("TEA", "R-TEA", Kind.TEA, Method.PER_QUANTITY, 20_000,
                8_000, TaxClass.EXEMPT));
        // 退掉一道：比例跟着少，固定不变，低消差额变多
        assertThat(quote(TWO_DISHES.subList(0, 1), fee("FIXED", Kind.SERVICE), fee("RATE", Kind.SERVICE),
                fee("MIN", Kind.MINIMUM)).fees()).extracting(FeeResult::amountMinor)
                .containsExactly(3_000L, 1_000L, 40_000L);
        // 整桌合计之后才取整到元：10.5 × 2 = 21 元的一成是 2.1 元，收 2 元
        assertThat(quote(List.of(new Line("L1", 1_050, null), new Line("L2", 1_050, null)), fee("RATE", Kind.SERVICE))
                .totalMinor()).isEqualTo(200);
    }

    /** 低消 500，点了 500、赠掉 200：低消按赠掉之前算不补收，服务费按 300 算 */
    @Test
    void giftedDishesPayNoServiceChargeButStillCountTowardsTheMinimum() {
        var gifted = List.of(new Line("L1", 30_000, null), new Line("L2", 0, 20_000L));
        assertThat(quote(gifted, fee("RATE", Kind.SERVICE), fee("MIN", Kind.MINIMUM)).fees())
                .extracting(FeeResult::amountMinor).containsExactly(3_000L, 0L);
        var plain = List.of(new Line("L1", 30_000, null), new Line("L2", 0, null));
        assertThat(quote(plain, fee("MIN", Kind.MINIMUM)).totalMinor()).isEqualTo(20_000);
    }

    @Test
    void waivedAndDisabledRulesCostNothingAndTheRestIsStillCharged() {
        var waived = new Fee("FIXED", null, Kind.SERVICE, BigDecimal.ONE, "TABLE", "店长免收");
        var disabled = new Fee("OFF", "R-OLD", Kind.SERVICE, BigDecimal.ONE, "PERSON", null);
        var quote = quote(TWO_DISHES, waived, disabled, fee("RATE", Kind.SERVICE));
        assertThat(quote.fees()).extracting(FeeResult::amountMinor).containsExactly(0L, 0L, 2_000L);
        assertThat(quote.totalMinor()).isEqualTo(2_000);
    }

    @Test
    void theVersionIsOnlyComparedWhenGiven() {
        assertThat(quote(TWO_DISHES, fee("FIXED", Kind.SERVICE)).fees().getFirst().revisionNo()).isEqualTo("R-FIXED");
        assertThat(quote(TWO_DISHES, new Fee("FIXED", "R-FIXED", Kind.SERVICE, BigDecimal.ONE, "TABLE", null))
                .totalMinor()).isEqualTo(3_000);
        refused(ErrorCode.CONFLICT, new Fee("FIXED", "R-OLD", Kind.SERVICE, BigDecimal.ONE, "TABLE", null));
    }

    @Test
    void whatDoesNotMatchTheRuleIsRefused() {
        refused(ErrorCode.NOT_FOUND, fee("NONE", Kind.SERVICE));
        assertThatThrownBy(() -> quote(List.of(), fee("FIXED", Kind.SERVICE)))
                .satisfies(e -> code(e, ErrorCode.BAD_REQUEST));
        refused(ErrorCode.CONFLICT, new Fee("TEA", null, Kind.TEA, BigDecimal.ONE, "TABLE", null));
        refused(ErrorCode.CONFLICT, fee("MIN", Kind.SERVICE));
        assertThatThrownBy(() -> port.quote(new Query(SCOPE, "CNY", TWO_DISHES, List.of(fee("FIXED", Kind.SERVICE)))))
                .satisfies(e -> code(e, ErrorCode.CONFLICT));
        refused(ErrorCode.BAD_REQUEST, new Fee("PACK", null, Kind.PACKAGING, BigDecimal.ONE, "PIECE", null));
        refused(ErrorCode.BAD_REQUEST, new Fee("TEA", null, Kind.TEA, BigDecimal.ZERO, "PERSON", null));
        refused(ErrorCode.BAD_REQUEST, fee("FIXED", Kind.SERVICE), fee("FIXED", Kind.SERVICE));
        for (var lines : List.of(List.of(new Line("L1", 1, null), new Line("L1", 1, null)),
                List.of(new Line("L1", -1, null)), List.of(new Line("L1", 1, -1L)))) {
            assertThatThrownBy(() -> quote(lines, fee("FIXED", Kind.SERVICE)))
                    .satisfies(e -> code(e, ErrorCode.BAD_REQUEST));
        }
    }

    private void rule(String no, String status, Kind kind, Method method, String unit, long amount, Integer rateBp,
            TaxClass taxClass) {
        doReturn(new Rule(SCOPE, no, "R-" + no, 0, status,
                new Definition(kind, method, unit, "TWD", amount, rateBp, taxClass))).when(rules).get(any(), eq(no));
    }

    private Quote quote(List<Line> lines, Fee... fees) {
        return port.quote(new Query(SCOPE, "TWD", lines, List.of(fees)));
    }

    private static Fee fee(String no, Kind kind) {
        return new Fee(no, null, kind, BigDecimal.ONE, "TABLE", null);
    }

    private static Fee tea(int people) {
        return new Fee("TEA", null, Kind.TEA, BigDecimal.valueOf(people), "PERSON", null);
    }

    private void refused(ErrorCode code, Fee... fees) {
        assertThatThrownBy(() -> quote(TWO_DISHES, fees)).satisfies(e -> code(e, code));
    }

    private static void code(Throwable e, ErrorCode code) {
        assertThat(((BizException) e).errorCode()).isEqualTo(code);
    }
}
