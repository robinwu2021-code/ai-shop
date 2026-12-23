package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.trade.mapper.CashShiftMapper;
import ai.neargo.shop.trade.mapper.CashShiftMapper.Cash;
import ai.neargo.shop.trade.mapper.CashShiftMapper.ShiftRow;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.payment.OrderPaymentTimes;
import ai.neargo.shop.trade.service.CashShiftCodes.ShiftStatus;
import ai.neargo.shop.trade.service.CashShiftService.Counter;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.apache.ibatis.exceptions.PersistenceException;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** 线上单当面收款那一行的真 SQL：现金进当班班次，一笔付款记不成两行（TDD-线上单当面收款与备注取消 §2.2） */
class GroupOfflineReceiptSqlTest {

    private static final Instant OPENED = Instant.parse("2026-12-23T00:00:00Z");
    private static final Instant RECEIVED = Instant.parse("2026-12-23T03:00:00Z");
    private static final Instant NOW = Instant.parse("2026-12-23T04:00:00Z");

    private SqlSession session;
    private OfflinePaymentMapper receipts;

    @BeforeEach
    void open() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:group_offline_" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        new JdbcTemplate(ds).execute("CREATE TABLE ord_payment(id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                + "tenant_no VARCHAR(32),entity_no VARCHAR(32),store_no VARCHAR(32),record_no VARCHAR(32),"
                + "amount_minor BIGINT,currency CHAR(3),method VARCHAR(16),pay_group_no VARCHAR(32),"
                + "store_order_no VARCHAR(32),biz_type VARCHAR(16),biz_no VARCHAR(32),source VARCHAR(16),"
                + "purpose VARCHAR(16),status VARCHAR(10),request_key VARCHAR(64),received_at DATETIME(3),"
                + "recorded_by VARCHAR(32),cash_shift_no VARCHAR(32),deleted INT DEFAULT 0,"
                + "UNIQUE(entity_no,source,request_key))");
        var config = new Configuration(new Environment("t", new JdbcTransactionFactory(), ds));
        config.setMapUnderscoreToCamelCase(true);
        config.addMapper(CashShiftMapper.class);
        config.addMapper(OfflinePaymentMapper.class);
        session = new SqlSessionFactoryBuilder().build(config).openSession(true);
        receipts = session.getMapper(OfflinePaymentMapper.class);
    }

    @AfterEach
    void close() {
        session.close();
    }

    @Test
    @DisplayName("现金算进确认人当班的班次，也读得回方式")
    void cashCountsInTheConfirmersShift() {
        insert("CASH", "R1");
        assertThat(cashOf("U1")).isEqualTo(new Cash(3000, 0));
        assertThat(cashOf("U2")).as("别人的班").isEqualTo(new Cash(0, 0));
        assertThat(receipts.groupOfflineMethod("E1", "PG1")).isEqualTo("CASH");
        assertThat(receipts.groupOfflineMethod("E1", "PG2")).isNull();
    }

    @Test
    @DisplayName("银行转账不算现金")
    void transfersAreNotCash() {
        insert("TRANSFER", "R1");
        assertThat(cashOf("U1")).isEqualTo(new Cash(0, 0));
    }

    @Test
    @DisplayName("同一笔付款第二行写不进去")
    void onePaymentIsOneRow() {
        insert("CASH", "R1");
        assertThatThrownBy(() -> insert("CASH", "R2")).isInstanceOf(PersistenceException.class);
        assertThat(cashOf("U1")).isEqualTo(new Cash(3000, 0));
    }

    private void insert(String method, String recordNo) {
        assertThat(receipts.insertGroupOffline("E1", "S1", recordNo, 3000L, "TWD", method, "PG1", "SO1", "U1",
                OrderPaymentTimes.utc(RECEIVED))).isEqualTo(1);
    }

    private Cash cashOf(String cashier) {
        var shift = new ShiftRow("CS1", "D1", LocalDate.of(2026, 12, 23), "POS1", "CS1", cashier, "TWD",
                ShiftStatus.OPEN, OrderPaymentTimes.utc(OPENED), null, null, null, null, null);
        return session.getMapper(CashShiftMapper.class).cash(new Counter("E1", "S1", cashier, false), shift, "TWD",
                OrderPaymentTimes.utc(NOW));
    }
}
