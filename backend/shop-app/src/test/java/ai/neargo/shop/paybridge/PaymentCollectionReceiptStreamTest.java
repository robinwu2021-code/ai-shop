package ai.neargo.shop.paybridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizIdentityResolver;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.store.MemoryTokenStore;
import ai.neargo.shop.auth.TokenStore;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** TDD-收款播报与站内信拆分 AC2–AC4：播报直接按门店读收款回执。帧数据在这里是 Map 的 key=value 文本。 */
class PaymentCollectionReceiptStreamTest {

    private DriverManagerDataSource ds;
    private JdbcTemplate db;
    private PaymentCollectionProperties p;
    private PaymentCollectionSecurity security;
    private BizIdentityResolver identities;
    private MemoryTokenStore tokens;
    private final Clock clock = Clock.systemUTC();
    private final LoginUser user = LoginUser.merchantByUser("USER", "test");
    private final BizContext ctx = new BizContext("ENTITY", Set.of(), Set.of(), Set.of("STORE"), "STORE", true);

    static final class Emitter extends SseEmitter {
        final List<String> frames = new CopyOnWriteArrayList<>();
        Emitter() { super(0L); }
        @Override public void send(SseEventBuilder frame) throws IOException {
            frames.add(frame.build().stream().map(x -> String.valueOf(x.getData()))
                    .collect(java.util.stream.Collectors.joining()));
        }
        @Override public void complete() { }
        @Override public void completeWithError(Throwable error) { }
        boolean has(String text) { return frames.stream().anyMatch(f -> f.contains(text)); }
    }

    @BeforeEach
    void setUp() {
        ds = new DriverManagerDataSource("jdbc:h2:mem:rs-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        db = new JdbcTemplate(ds);
        db.execute("CREATE TABLE payment_collection_receipt(environment VARCHAR(16),event_id VARCHAR(64),"
                + "pay_order_no VARCHAR(64),payload_sha256 VARCHAR(64),receipt_no VARCHAR(32),payload TEXT,"
                + "store_no VARCHAR(32),entity_no VARCHAR(32),created_at BIGINT,projected_at BIGINT)");
        p = new PaymentCollectionProperties();
        p.setEnabled(true);
        p.setPollMs(30);
        p.setCursorSecret("test-cursor-secret-at-least-32-characters");
        security = new PaymentCollectionSecurity(p, clock);
        identities = mock(BizIdentityResolver.class);
        when(identities.resolveStrict(any(), eq("STORE"))).thenReturn(ctx);
        tokens = new MemoryTokenStore(Duration.ofHours(1));
    }

    private void receipt(String no, String order, String store, String entity, long at) {
        db.update("INSERT INTO payment_collection_receipt(environment,event_id,pay_order_no,payload_sha256,receipt_no,"
                        + "payload,store_no,entity_no,created_at) VALUES ('PRODUCTION',?,?,'h',?,?,?,?,?)",
                "PAYMENT_SUCCEEDED|" + order + "|2", order, no,
                "{\"succeededAt\":" + (at - 5) + ",\"paidMinor\":100,\"market\":\"TW\",\"currency\":\"TWD\",\"paymentMethod\":\"CARD_WEB\"}", store, entity, at);
    }

    private static void await(Emitter e, String text) throws InterruptedException {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (!e.has(text) && System.nanoTime() < until) Thread.sleep(20);
    }

    private static String lastId(Emitter e) {
        String id = null;
        for (String f : e.frames) {
            Matcher m = Pattern.compile("id:([^\\n]+)").matcher(f);
            while (m.find()) id = m.group(1).trim();
        }
        return id;
    }

    @Test
    void liveReceiptOfOwnStoreIsBroadcastWithReceiptFieldsAndNoMessageNo() throws Exception {
        String token = tokens.issue(TokenStore.SessionData.of(user));
        var e = new Emitter();
        try (var stream = new PaymentCollectionStream(ds, p, security, identities, tokens,
                mock(PaymentCollectionProjection.class), clock, () -> e)) {
            stream.open(user, ctx, token, null);
            await(e, "event:ready");
            receipt("PCR1", "PO1", "STORE", "ENTITY", clock.millis());
            receipt("PCR9", "PO9", "OTHER", "ENTITY", clock.millis());
            receipt("PCR8", "PO8", "STORE", "OTHER_ENTITY", clock.millis());
            await(e, "PCR1");
            String frame = e.frames.stream().filter(f -> f.contains("payment.succeeded")).findFirst().orElseThrow();
            assertTrue(frame.contains("receiptNo=PCR1"), frame);
            assertTrue(frame.contains("payOrderNo=PO1"), frame);
            assertTrue(frame.contains("amountMinor=100"), frame);
            assertTrue(frame.contains("currency=TWD"), frame);
            assertTrue(frame.contains("delivery=live"), frame);
            assertFalse(frame.contains("messageNo"), frame);
            assertTrue(frame.contains("methodLabel=信用卡"), frame);
            assertTrue(frame.contains("speech={text=收到新台幣一元。, locale=zh-TW, voice=zh-TW-HsiaoChenNeural}"), frame);
            Thread.sleep(150);
            assertFalse(e.has("PCR9"), "other store must not be broadcast");
            assertFalse(e.has("PCR8"), "other entity must not be broadcast");
        }
    }

    @Test
    void sameMillisecondReceiptsAreBothDeliveredOnce() throws Exception {
        String token = tokens.issue(TokenStore.SessionData.of(user));
        var e = new Emitter();
        try (var stream = new PaymentCollectionStream(ds, p, security, identities, tokens,
                mock(PaymentCollectionProjection.class), clock, () -> e)) {
            stream.open(user, ctx, token, null);
            await(e, "event:ready");
            long at = clock.millis() + 1;
            receipt("PCRA", "POA", "STORE", "ENTITY", at);
            receipt("PCRB", "POB", "STORE", "ENTITY", at);
            await(e, "PCRB");
            Thread.sleep(150);
            assertEquals(1, e.frames.stream().filter(f -> f.contains("receiptNo=PCRA")).count());
            assertEquals(1, e.frames.stream().filter(f -> f.contains("receiptNo=PCRB")).count());
        }
    }

    @Test
    void resumeReplaysOnlyAfterCursorAndRejectsFutureCursor() throws Exception {
        String token = tokens.issue(TokenStore.SessionData.of(user));
        long t = clock.millis();
        receipt("PCR1", "PO1", "STORE", "ENTITY", t - 3000);
        var first = new Emitter();
        String cursor;
        try (var stream = new PaymentCollectionStream(ds, p, security, identities, tokens,
                mock(PaymentCollectionProjection.class), clock, () -> first)) {
            stream.open(user, ctx, token, null);
            await(first, "event:ready");
            cursor = lastId(first);
        }
        receipt("PCR2", "PO2", "STORE", "ENTITY", t - 1000);
        var second = new Emitter();
        try (var stream = new PaymentCollectionStream(ds, p, security, identities, tokens,
                mock(PaymentCollectionProjection.class), clock, () -> second)) {
            stream.open(user, ctx, token, cursor);
            await(second, "PCR2");
            Thread.sleep(150);
            assertTrue(second.has("delivery=replay"));
            assertFalse(second.has("PCR1"), "receipts at or before the cursor are not replayed");
        }
        String future = security.cursor(PaymentCollectionProjection.scope(user, "ENTITY", "STORE"), t + 60_000);
        var third = new Emitter();
        try (var stream = new PaymentCollectionStream(ds, p, security, identities, tokens,
                mock(PaymentCollectionProjection.class), clock, () -> third)) {
            stream.open(user, ctx, token, future);
            assertTrue(third.has("resync_required"));
        }
    }
}
