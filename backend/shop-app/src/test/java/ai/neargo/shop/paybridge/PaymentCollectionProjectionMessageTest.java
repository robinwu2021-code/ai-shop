package ai.neargo.shop.paybridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizIdentityResolver;
import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.message.MessageService;
import ai.neargo.shop.message.NotifyScene;
import ai.neargo.shop.message.entity.MsgMessage;
import ai.neargo.shop.message.notify.MerchantNotifyPrefs;
import ai.neargo.shop.message.notify.PushSender;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.user.PaymentCollectionFactsPort;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.json.JsonMapper;

/** TDD-收款播报与站内信拆分 AC1、AC5：投影只经通知模块发站内信，不再写游标与队列表。 */
class PaymentCollectionProjectionMessageTest {

    private static final String PAYLOAD = """
            {"schemaVersion":2,"stateVersion":2,"eventId":"PAYMENT_SUCCEEDED|O8|2","eventType":"PAYMENT_SUCCEEDED",\
            "payAppId":1,"sourceType":"CHECKOUT","sourceId":1,"payOrderNo":"PO1","outOrderNo":"OO1",\
            "bizType":"CHECKOUT_QR","bizNo":"B1","storeId":2076,"market":"TW","currency":"TWD",\
            "amountMinor":100,"paidMinor":100,"paymentNo":"PAY1","outTradeNo":"RQ1","payChannel":"NEWEBPAY",\
            "channelTradeNo":"T1","succeededAt":1000,"storeNo":"STORE","tenantNo":"MAIN","entityNo":"ENTITY"}""";

    @Test
    void sendsCollectionMessageThroughNotificationModuleWithBizRefAndMarksProjected() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:pj-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        var db = new JdbcTemplate(ds);
        db.execute("CREATE TABLE payment_collection_receipt(environment VARCHAR(16),event_id VARCHAR(64),"
                + "pay_order_no VARCHAR(64),payload_sha256 VARCHAR(64),receipt_no VARCHAR(32),payload TEXT,"
                + "store_no VARCHAR(32),entity_no VARCHAR(32),created_at BIGINT,projected_at BIGINT)");
        db.update("INSERT INTO payment_collection_receipt(environment,event_id,pay_order_no,payload_sha256,receipt_no,"
                + "payload,store_no,entity_no,created_at) VALUES ('PRODUCTION','PAYMENT_SUCCEEDED|O8|2','PO1','h','PCR1',?,"
                + "'STORE','ENTITY',1)", PAYLOAD);

        var messages = mock(MessageService.class);
        var identities = mock(BizIdentityResolver.class);
        var ctx = new BizContext("ENTITY", Set.of(), Set.of(), Set.of("STORE"), "STORE", true);
        when(identities.resolveStrict(any(), eq("STORE"))).thenReturn(ctx);
        var markets = mock(MarketPort.class);
        when(markets.find("TW")).thenReturn(Optional.of(
                new MarketPort.MarketBrief("TW", "台灣", "TWD", 2, "Asia/Taipei", 1, true)));
        var facts = mock(PaymentCollectionFactsPort.class);
        when(facts.activeAccounts("ENTITY")).thenReturn(List.of(new PaymentCollectionFactsPort.Account(null, "U1")));

        var projection = new PaymentCollectionProjection(ds, new DataSourceTransactionManager(ds),
                JsonMapper.builder().build(), messages, identities, markets, Clock.systemUTC(), facts);
        var event = new SysOutbox();
        event.setPayload("{\"receiptNo\":\"PCR1\"}");

        var prefs = mock(MerchantNotifyPrefs.class);
        var push = mock(PushSender.class);
        var pusher = new PaymentCollectionPush(projection, prefs, push, JsonMapper.builder().build());
        pusher.consume(event);
        verifyNoInteractions(push, messages);
        when(prefs.on("STORE", NotifyScene.COLLECTION_RECEIVED, "PUSH")).thenReturn(true);
        pusher.consume(event);
        verify(push).notify(MsgMessage.RECEIVER_STAFF, "U1", "收款成功", "TWD 1.00",
                "/pages/payment-order/index?payOrderNo=PO1&store=STORE");
        assertTrue(pusher.afterCommitOnly(), "推送不能放进投影的事务");

        projection.consume(event);
        projection.consume(event);

        verify(messages, times(1)).pushTo(eq(MsgMessage.RECEIVER_STAFF), eq("U1"), eq(MessageService.TRADE),
                eq("收款成功"), eq("TWD 1.00"), anyString(), anyString(),
                eq(new MessageService.BizRef("PAYMENT", "PO1", "STORE", "ENTITY")));
        verify(messages, never()).pushTo(anyString(), anyString(), anyString(), anyString(), anyString(),
                anyString(), anyString());
        assertNotNull(db.queryForObject("SELECT projected_at FROM payment_collection_receipt WHERE receipt_no='PCR1'",
                Long.class));
        assertEquals(Set.of("PAYMENT_COLLECTION_RECEIPT"), Set.copyOf(db.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema='PUBLIC'", String.class)));
    }
}
