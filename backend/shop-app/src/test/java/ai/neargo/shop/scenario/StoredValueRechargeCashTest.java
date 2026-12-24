package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.StoredValueTenderPort;
import ai.neargo.shop.spi.trade.StoredValueTenderPort.RechargeReceipt;
import ai.neargo.shop.trade.service.CashShiftService;
import ai.neargo.shop.trade.service.CashShiftService.Counter;
import ai.neargo.shop.trade.service.CashShiftService.OpenCmd;
import ai.neargo.shop.trade.service.CashShiftService.ShiftView;
import ai.neargo.shop.trade.service.MoneySummaryService;
import ai.neargo.shop.trade.service.MoneySummaryService.Money;
import ai.neargo.shop.trade.service.OfflineRecordService;
import ai.neargo.shop.trade.service.OfflineRecordService.CorrectCmd;
import ai.neargo.shop.trade.service.OfflineRecordService.RefundCmd;
import ai.neargo.shop.trade.service.OfflineRecordService.Scope;
import ai.neargo.shop.trade.service.OfflineRecordService.VoidCmd;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** 充值收的钱在交易库这一侧：进钱箱、单列、不能当普通收款改。 */
@SpringBootTest(properties =
        "spring.datasource.url=jdbc:h2:mem:stored-value-cash;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
class StoredValueRechargeCashTest {

    @Autowired private StoredValueTenderPort tender;
    @Autowired private CashShiftService shifts;
    @Autowired private MoneySummaryService money;
    @Autowired private OfflineRecordService records;
    @Autowired private JdbcTemplate db;

    private final String entity = "M-SVC-" + UUID.randomUUID().toString().substring(0, 12);
    private final String store = "S-SVC-" + UUID.randomUUID().toString().substring(0, 12);

    @BeforeEach
    void openStore() {
        StoreOwnerFixture.store(db, entity, store);
    }

    @Test
    void recharge_cash_counts_in_drawer_not_in_sales() {
        Counter clerk = new Counter(entity, store, "U1", false);
        shifts.open(clerk, new OpenCmd("POS-1", "local-1", 0, Instant.now().minus(Duration.ofMinutes(1))));
        String currency = shifts.current(clerk).currency();
        String recordNo = receive(currency);
        assertThat(receive(currency)).as("恢复任务重做").isEqualTo(recordNo);

        assertThat(shifts.current(clerk)).extracting(ShiftView::expectedMinor).isEqualTo(10000L);
        assertThat(money.summary(entity, List.of(store), null, null).money())
                .extracting(Money::method, Money::orderKind, Money::collectedMinor)
                .containsExactly(tuple("SV_RECHARGE", null, 10000L));
        assertThat(records.summary(scope(), null, null)).satisfies(s -> {
            assertThat(s.amountMinor()).isEqualTo(10000);
            assertThat(s.rechargeMinor()).isEqualTo(10000);
        });

        tender.reverseRecharge(entity, store, "SVR1", "U1", Instant.now());
        tender.reverseRecharge(entity, store, "SVR1", "U1", Instant.now());
        assertThat(shifts.current(clerk).expectedMinor()).isZero();
    }

    @Test
    void recharge_record_cannot_be_voided_or_corrected() {
        String no = receive("CNY");
        long version = records.list(scope(), new OfflineRecordService.ListQuery(null, null, null, null, null, null,
                null, 20)).items().getFirst().version();
        locked(() -> records.voidRecord(scope(), no, new VoidCmd("记错", version)));
        locked(() -> records.correct(scope(), no, new CorrectCmd(1, "CNY", "CASH", null, "记错", version)));
        locked(() -> records.refundCash(scope(), no, new RefundCmd(10000, "退", version)));
    }

    private String receive(String currency) {
        return tender.recordRecharge(new RechargeReceipt(entity, store, "SVR1", "CASH", 10000, currency, null, "U1",
                Instant.now()));
    }

    private Scope scope() {
        return new Scope(entity, store, "U1");
    }

    private static void locked(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.SV_RECORD_LOCKED));
    }
}
