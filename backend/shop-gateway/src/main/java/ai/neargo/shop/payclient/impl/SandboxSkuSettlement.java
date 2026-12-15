package ai.neargo.shop.payclient.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.event.EventPublisher;
import ai.neargo.shop.pay.acquiring.service.MerchantPaymentQueryService.Detail;
import ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.spi.product.StockPort.SkuQty;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import java.util.List;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Test-only bridge for a single-SKU, full-refund retail checkout. */
@Component
@ConditionalOnProperty(name = "shop.pay.sandbox-sku.enabled", havingValue = "true")
final class SandboxSkuSettlement {
    private static final String CURRENCY = "TWD";
    private static final String CHANNEL = "NEWEBPAY_TEST";
    private static final long AMOUNT = 100;
    private final JdbcTemplate db;
    private final TransactionTemplate writes;
    private final StockPort stock;
    private final StoreOrderSettlementService settlements;
    private final EventPublisher events;
    private final String store;
    private final String sku;

    SandboxSkuSettlement(@Qualifier(ModuleDataSources.TRADE_DATA_SOURCE) DataSource source,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager,
            @Qualifier("stockPortImpl") StockPort stock, StoreOrderSettlementService settlements, EventPublisher events,
            @Value("${shop.pay.sandbox-sku.store-no}") String store,
            @Value("${shop.pay.sandbox-sku.sku-no}") String sku) {
        db = new JdbcTemplate(source);
        writes = new TransactionTemplate(manager);
        this.stock = stock;
        this.settlements = settlements;
        this.events = events;
        this.store = store;
        this.sku = sku;
    }

    boolean appliesTo(String storeNo) {
        return store.equals(storeNo);
    }

    void reserve(String sub, Long amount) {
        if (sub == null || amount == null || amount != AMOUNT) throw BizException.of(ErrorCode.BAD_REQUEST);
        writes.executeWithoutResult(tx -> {
            var rows = db.query("""
                    SELECT s.pay_group_no, i.sku_no, i.qty, o.currency, o.pay_amount
                    FROM ord_store_order s JOIN ord_pay_group o ON o.pay_group_no=s.pay_group_no AND o.tenant_no=s.tenant_no
                    JOIN ord_item i ON i.store_order_no=s.store_order_no AND i.pay_group_no=s.pay_group_no AND i.tenant_no=s.tenant_no
                    WHERE s.tenant_no='MAIN' AND s.store_no=? AND s.store_order_no=?
                      AND s.admission_kind='STORE_SALE' AND s.status='WAIT_PAY'
                      AND s.deleted=0 AND o.deleted=0 AND i.deleted=0
                    FOR UPDATE
                    """, (rs, i) -> new Sale(rs.getString(1), rs.getString(2), rs.getInt(3), rs.getString(4), rs.getLong(5)),
                    store, sub);
            if (rows.size() != 1) throw BizException.of(ErrorCode.CONFLICT);
            var sale = rows.getFirst();
            if (!sku.equals(sale.sku()) || sale.quantity() != 1 || !CURRENCY.equals(sale.currency())
                    || sale.amount() != AMOUNT) throw BizException.of(ErrorCode.CONFLICT);
            if (db.queryForObject("SELECT COUNT(*) FROM sandbox_sku_sale WHERE sub_order_no=?", Integer.class, sub) != 0) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
            if (!stock.lock(sale.order(), items(sub)).isEmpty()) throw BizException.of(ErrorCode.STOCK_NOT_ENOUGH);
            db.update("INSERT INTO sandbox_sku_sale(sub_order_no,order_no,store_no,sku_no) VALUES (?,?,?,?)",
                    sub, sale.order(), store, sku);
        });
    }

    void bind(String sub, String payOrder) {
        if (db.update("""
                UPDATE sandbox_sku_sale SET pay_order_no=?
                WHERE sub_order_no=? AND store_no=? AND pay_order_no IS NULL
                """, payOrder, sub, store) != 1) throw BizException.of(ErrorCode.CONFLICT);
    }

    void accept(Detail detail) {
        var row = detail.row();
        if (row.bizRef() == null || !"SANDBOX_H5".equals(row.bizRef().kind()) || !CURRENCY.equals(row.currency())
                || row.amountMinor() != AMOUNT) return;
        writes.executeWithoutResult(tx -> {
            var rows = db.query("""
                    SELECT sub_order_no,order_no,phase,pay_refund_no FROM sandbox_sku_sale
                    WHERE store_no=? AND sku_no=? AND pay_order_no=? FOR UPDATE
                    """, (rs, i) -> new Link(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)),
                    store, sku, row.payOrderNo());
            if (rows.isEmpty()) return;
            var link = rows.getFirst();
            if ("RESERVED".equals(link.phase()) && "FAILED".equals(row.status()) && row.paidMinor() == 0) {
                stock.release(link.order());
                setPhase(link, "RELEASED", null);
                return;
            }
            if (!CHANNEL.equals(row.channel()) || row.paidMinor() != AMOUNT
                    || !"SUCCEEDED".equals(row.status()) && !"REFUNDED".equals(row.status())) return;
            if ("RESERVED".equals(link.phase())) {
                stock.confirm(link.order());
                if (!settlements.attachCollection(new PaidCollection(row.payOrderNo(), store, link.sub(), CURRENCY, AMOUNT, CHANNEL))) {
                    throw BizException.of(ErrorCode.CONFLICT);
                }
                setPhase(link, "PAID", null);
                link = new Link(link.sub(), link.order(), "PAID", null);
            }
            if (("PAID".equals(link.phase()) || "REFUNDED".equals(link.phase()))
                    && "REFUNDED".equals(row.status()) && row.refundedMinor() == AMOUNT) {
                var successful = detail.refunds().stream()
                        .filter(refund -> "SUCCEEDED".equals(refund.status()) && refund.amountMinor() == AMOUNT).toList();
                if (successful.size() != 1) throw BizException.of(ErrorCode.CONFLICT);
                String refund = successful.getFirst().payRefundNo();
                if ("PAID".equals(link.phase())) {
                    completeRefund(link, refund);
                } else if (!refund.equals(link.refund())) {
                    throw BizException.of(ErrorCode.CONFLICT);
                }
                events.publish(refund, new SandboxSkuRefunded(store, link.order(), link.sub(), row.payOrderNo(), refund));
            }
        });
    }

    private void completeRefund(Link link, String refund) {
        if (stock.restoreOriginal(refund, link.order(), items(link.sub())) != StockPort.RestoreResult.COMPLETED) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        if (db.update("""
                UPDATE ord_store_order SET status='REFUNDED',refunded_minor=?,refund_progress='FULL',version=version+1
                WHERE tenant_no='MAIN' AND store_no=? AND store_order_no=? AND pay_group_no=? AND status='COMPLETED'
                """, AMOUNT, store, link.sub(), link.order()) != 1) throw BizException.of(ErrorCode.CONFLICT);
        setPhase(link, "REFUNDED", refund);
    }

    boolean refundRecorded(SandboxSkuRefunded event) {
        return appliesTo(event.storeNo()) && db.queryForObject("""
                SELECT COUNT(*) FROM sandbox_sku_sale l
                JOIN ord_store_order s ON s.store_order_no=l.sub_order_no AND s.pay_group_no=l.order_no AND s.store_no=l.store_no
                JOIN prd_stock_lock k ON k.lock_no=l.order_no AND k.fulfillment_ref=l.sub_order_no
                    AND k.store_no=l.store_no AND k.sku_no=l.sku_no
                JOIN prd_stock_restore r ON r.original_lock_id=k.id AND r.purpose_no=l.pay_refund_no
                WHERE l.store_no=? AND l.sku_no=? AND l.order_no=? AND l.sub_order_no=? AND l.pay_order_no=?
                    AND l.pay_refund_no=? AND l.phase='REFUNDED' AND s.tenant_no='MAIN' AND s.status='REFUNDED'
                    AND s.refunded_minor=? AND k.status='CONFIRMED' AND k.qty=1 AND r.qty=1
                """, Long.class, store, sku, event.orderNo(), event.subOrderNo(), event.payOrderNo(), event.payRefundNo(), AMOUNT) == 1;
    }

    private void setPhase(Link link, String phase, String refund) {
        db.update("UPDATE sandbox_sku_sale SET phase=?,pay_refund_no=? WHERE sub_order_no=? AND store_no=?",
                phase, refund, link.sub(), store);
    }

    private List<SkuQty> items(String sub) {
        return List.of(new SkuQty(sku, 1, store, sub, 1));
    }

    private record Sale(String order, String sku, int quantity, String currency, long amount) {}
    private record Link(String sub, String order, String phase, String refund) {}
}
