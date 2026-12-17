package ai.neargo.shop.paybridge.impl;

import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.paybridge.PaymentCollectionProperties;
import ai.neargo.shop.paybridge.PaymentCollectionSecurity;
import ai.neargo.shop.paybridge.PaymentCollectionWork;
import ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection;
import ai.neargo.shop.spi.user.PaymentCollectionFactsPort;
import ai.neargo.shop.trade.service.StoreCollectionReceipts;
import java.util.LinkedHashMap;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * 与 {@link PaymentCollectionServiceImpl} 写同一张回执表，播报与站内信照旧读它。near-pay 对门店订单收款只发
 * {@code STORE_ORDER} 结果、不发收款事实，所以两边不会为同一支付单各写一条。
 */
public final class StoreCollectionReceiptsImpl implements StoreCollectionReceipts {

    private static final Logger log = LoggerFactory.getLogger(StoreCollectionReceiptsImpl.class);

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final OutboxEventBus events;
    private final PaymentCollectionFactsPort facts;
    private final ObjectMapper json;
    private final String environment;

    public StoreCollectionReceiptsImpl(DataSource ds, PlatformTransactionManager manager, OutboxEventBus events,
            PaymentCollectionFactsPort facts, ObjectMapper json, PaymentCollectionProperties properties) {
        jdbc = new JdbcTemplate(ds);
        transaction = new TransactionTemplate(manager);
        this.events = events;
        this.facts = facts;
        this.json = json;
        environment = properties.acceptedEnvironments().contains("PRODUCTION") ? "PRODUCTION" : "SANDBOX";
    }

    @Override
    public void record(PaidCollection paid) {
        var store = facts.storeByNo(paid.storeNo()).orElse(null);
        if (store == null) {
            log.warn("[store-collection-receipt] 门店 {} 不存在，收款 {} 不播报", paid.storeNo(), paid.payOrderNo());
            return;
        }
        long now = System.currentTimeMillis();
        String eventId = "PAYMENT_SUCCEEDED|" + paid.payOrderNo() + "|2";
        var fact = new LinkedHashMap<String, Object>();
        fact.put("schemaVersion", 2);
        fact.put("stateVersion", 2);
        fact.put("eventId", eventId);
        fact.put("eventType", "PAYMENT_SUCCEEDED");
        fact.put("payOrderNo", paid.payOrderNo());
        fact.put("bizType", "STORE_ORDER");
        fact.put("bizNo", paid.bizNo());
        fact.put("market", store.market());
        fact.put("currency", paid.currency());
        fact.put("amountMinor", paid.paidMinor());
        fact.put("paidMinor", paid.paidMinor());
        if (paid.paymentMethod() != null) fact.put("paymentMethod", paid.paymentMethod());
        if (paid.payChannel() != null) fact.put("payChannel", paid.payChannel());
        fact.put("succeededAt", paid.paidAt() == null ? now : paid.paidAt());
        fact.put("storeNo", store.storeNo());
        fact.put("entityNo", store.entityNo());
        String payload = json.writeValueAsString(fact);
        transaction.executeWithoutResult(status -> {
            String receipt = BizKey.next("PCR");
            jdbc.update("INSERT INTO payment_collection_receipt(environment,event_id,pay_order_no,payload_sha256,"
                            + "receipt_no,payload,store_no,entity_no,created_at) VALUES (?,?,?,?,?,?,?,?,?)"
                            + " ON DUPLICATE KEY UPDATE receipt_no=receipt_no",
                    environment, eventId, paid.payOrderNo(), PaymentCollectionSecurity.hash(payload), receipt, payload,
                    store.storeNo(), store.entityNo(), now);
            Long mine = jdbc.queryForObject("SELECT COUNT(*) FROM payment_collection_receipt WHERE receipt_no=?", Long.class,
                    receipt);
            if (mine != null && mine > 0) events.publish(new PaymentCollectionWork(receipt));
        });
    }
}
