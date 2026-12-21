package ai.neargo.shop.beauty.entity;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.beauty.entity.BtyServiceSubmission.Action;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.TradeState;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

/** 交易进度的取值与前进规则只在 {@link TradeState} 一处；库表约束与它同一组取值（TDD-美业结账改走零售门店订单 R7、R8）。 */
class BtyServiceSubmissionTradeStateTest {
    @Test
    void onlyMovesForward() {
        assertThat(TradeState.canAdvance(TradeState.PLACING, TradeState.AWAITING_PAYMENT)).isTrue();
        assertThat(TradeState.canAdvance(TradeState.PLACING, TradeState.UNKNOWN)).isTrue();
        assertThat(TradeState.canAdvance(TradeState.UNKNOWN, TradeState.PAID)).isTrue();
        assertThat(TradeState.canAdvance(TradeState.AWAITING_PAYMENT, TradeState.CANCELLING)).isTrue();
        assertThat(TradeState.canAdvance(TradeState.CANCELLING, TradeState.PAID)).isTrue();
        assertThat(TradeState.canAdvance(TradeState.CANCELLING, TradeState.CANCELLED)).isTrue();
        assertThat(TradeState.canAdvance(TradeState.PAID, TradeState.REFUNDED)).isTrue();

        assertThat(TradeState.canAdvance(TradeState.AWAITING_PAYMENT, TradeState.PLACING)).isFalse();
        assertThat(TradeState.canAdvance(TradeState.PAID, TradeState.AWAITING_PAYMENT)).isFalse();
        assertThat(TradeState.canAdvance(TradeState.PAID, TradeState.CANCELLED)).isFalse();
        assertThat(TradeState.canAdvance(TradeState.AWAITING_PAYMENT, TradeState.AWAITING_PAYMENT)).isFalse();
        assertThat(TradeState.canAdvance(null, TradeState.PLACING)).isFalse();
        for (String terminal : List.of(TradeState.REJECTED, TradeState.CANCELLED, TradeState.REFUNDED)) {
            assertThat(TradeState.terminal(terminal)).isTrue();
            for (String any : TradeState.ALL) assertThat(TradeState.canAdvance(terminal, any)).isFalse();
        }
        assertThat(TradeState.ACTIVE).doesNotContain(TradeState.REJECTED, TradeState.CANCELLED, TradeState.REFUNDED);
        assertThat(TradeState.ACTIVE_SQL).isEqualTo("'PLACING','UNKNOWN','AWAITING_PAYMENT','CANCELLING','PAID'");
        assertThat(Action.TRADE_SQL).isEqualTo("'STORE_SALE','APPOINTMENT_PREPAY'");
    }

    @Test
    void tableCheckListsExactlyTheseStates() throws IOException {
        String migration = new String(new ClassPathResource("db/industry/beauty/V2__store_sale.sql").getInputStream()
                .readAllBytes(), StandardCharsets.UTF_8);
        var check = Pattern.compile("ck_bty_service_submission_trade` CHECK \\(.*?IN\\s*\\(([^)]*)\\)", Pattern.DOTALL)
                .matcher(migration);
        assertThat(check.find()).isTrue();
        assertThat(Arrays.stream(check.group(1).split(",")).map(s -> s.trim().replace("'", "")).toList())
                .isEqualTo(TradeState.ALL);
        assertThat(migration).contains("'" + BtyTradeBinding.ADMISSION_STORE_SALE + "'",
                "'" + BtyTradeBinding.SOURCE_STORE_ORDER + "'");
    }
}
