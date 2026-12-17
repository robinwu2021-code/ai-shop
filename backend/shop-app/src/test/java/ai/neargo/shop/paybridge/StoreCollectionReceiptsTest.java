package ai.neargo.shop.paybridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.paybridge.impl.StoreCollectionReceiptsImpl;
import ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection;
import ai.neargo.shop.spi.user.PaymentCollectionFactsPort;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.ObjectMapper;

/** 订单领域 F5：订单的收款码、付款链接到账后写一条回执，播报与站内信读得懂它。 */
class StoreCollectionReceiptsTest {

    @Test
    void oneReceiptPerPaymentReadableByTheBroadcast() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:scr-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        var db = new JdbcTemplate(ds);
        db.execute("CREATE TABLE payment_collection_receipt(environment VARCHAR(16),event_id VARCHAR(128),"
                + "pay_order_no VARCHAR(64),payload_sha256 VARCHAR(64),receipt_no VARCHAR(64),payload TEXT,"
                + "store_no VARCHAR(64),entity_no VARCHAR(64),created_at BIGINT,projected_at BIGINT,"
                + "PRIMARY KEY(environment,event_id))");
        var events = mock(OutboxEventBus.class);
        var facts = mock(PaymentCollectionFactsPort.class);
        when(facts.storeByNo("S1")).thenReturn(Optional.of(new PaymentCollectionFactsPort.StoreFact(1, "MAIN", "S1", "E1", "TW")));
        var json = new ObjectMapper();
        var receipts = new StoreCollectionReceiptsImpl(ds, new DataSourceTransactionManager(ds), events, facts, json,
                new PaymentCollectionProperties());
        var paid = new PaidCollection("PYO1", "S1", "OS1", "TWD", 12300, "LINEPAY", "LINE_PAY", "PAY_LINK", 1_000L);

        receipts.record(paid);
        receipts.record(paid);
        receipts.record(new PaidCollection("PYO2", "GONE", "OS2", "TWD", 100, "LINEPAY"));

        var row = db.queryForMap("SELECT * FROM payment_collection_receipt");
        assertThat(row.get("STORE_NO")).isEqualTo("S1");
        assertThat(row.get("ENTITY_NO")).isEqualTo("E1");
        var fact = json.readValue(db.queryForObject("SELECT payload FROM payment_collection_receipt", String.class),
                PaymentCollectionFact.class);
        assertThat(fact.paidMinor()).isEqualTo(12300);
        assertThat(fact.succeededAt()).isEqualTo(1000);
        assertThat(fact.paymentMethod()).isEqualTo("LINE_PAY");
        assertThat(fact.payChannel()).isEqualTo("LINEPAY");
        assertThat(fact.market()).isEqualTo("TW");
        assertThat(fact.payOrderNo()).isEqualTo("PYO1");
        verify(events, times(1)).publish(any());
    }
}
