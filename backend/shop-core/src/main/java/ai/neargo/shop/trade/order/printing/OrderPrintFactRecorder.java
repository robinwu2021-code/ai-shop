package ai.neargo.shop.trade.order.printing;

import ai.neargo.shop.print.api.*;
import ai.neargo.shop.store.entity.BizPrintFact;
import ai.neargo.shop.trade.entity.*;
import ai.neargo.shop.trade.order.mapper.*;
import ai.neargo.shop.trade.order.service.lifecycle.PaymentLifecycleService.ConfirmedPayment;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;

import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.*;
import java.time.*;
import java.util.*;

@Component
public class OrderPrintFactRecorder {
    private final PaymentMapper orders;
    private final StoreOrderMapper subs;
    private final OrderItemMapper items;
    private final ObjectMapper json;

    public OrderPrintFactRecorder(
            PaymentMapper o, StoreOrderMapper s, OrderItemMapper i, ObjectMapper j) {
        orders = o;
        subs = s;
        items = i;
        json = j;
    }

    public BizPrintFact capturePaidSubOrder(
            String orderNo, String subNo, ConfirmedPayment confirmed) {
        var order = orders.selectOne(new QueryWrapper<OrdOrder>().eq("pay_group_no", orderNo));
        var sub =
                subs.selectOne(
                        new QueryWrapper<OrdSubOrder>()
                                .eq("pay_group_no", orderNo)
                                .eq("store_order_no", subNo));
        if (order == null || sub == null)
            throw new IllegalStateException("Print source order missing");
        var lines =
                items.selectList(
                        new QueryWrapper<OrdItem>()
                                .eq("pay_group_no", orderNo)
                                .eq("store_order_no", subNo)
                                .orderByAsc("id"));
        String tenant = order.getTenantNo() == null ? "MAIN" : order.getTenantNo();
        String store =
                sub.getStoreNo() == null || sub.getStoreNo().isBlank()
                        ? "UNASSIGNED"
                        : sub.getStoreNo();
        var diagnostics = new ArrayList<String>();
        if (store.equals("UNASSIGNED")) diagnostics.add("print.sourceStoreMissing");
        if (sub.getEntityNo() == null)
            throw new IllegalStateException("Paid suborder has no entity");
        if (lines.isEmpty() || lines.size() > 500) diagnostics.add("print.sourceLinesInvalid");
        Long goods = sub.getGoodsAmount(),
                discount = sub.getDiscountAmount(),
                freight = sub.getFreightAmount(),
                paid = sub.getPayAmount();
        if (goods == null || discount == null || freight == null || paid == null)
            diagnostics.add("print.sourceMoneyMissing");
        else if (BigInteger.valueOf(goods)
                        .subtract(BigInteger.valueOf(discount))
                        .add(BigInteger.valueOf(freight))
                        .compareTo(BigInteger.valueOf(paid))
                != 0) diagnostics.add("print.sourceCompositionUnsupported");
        if (sub.getWeighAdjustMinor() != null && sub.getWeighAdjustMinor() != 0)
            diagnostics.add("print.sourceAdjustmentUnsupported");
        String currency = order.getCurrency();
        int scale = 2;
        try {
            scale = Currency.getInstance(currency).getDefaultFractionDigits();
            if (scale < 0) throw new IllegalArgumentException();
        } catch (Exception e) {
            diagnostics.add("print.sourceCurrencyMissing");
            currency = currency == null ? "" : currency;
        }
        if (order.getPaidAt() == null || order.getCreatedAt() == null)
            diagnostics.add("print.sourceTimeMissing");
        String identity =
                (order.getPayAmount() != null && order.getPayAmount() == 0)
                        ? "NO_CASH:" + orderNo
                        : confirmed.channel() + ":" + confirmed.tradeNo();
        if (!identity.startsWith("NO_CASH:")
                && (confirmed.tradeNo() == null || confirmed.tradeNo().isBlank()))
            diagnostics.add("print.sourcePaymentEvidenceMissing");
        String factNo = "OF" + UUID.randomUUID().toString().replace("-", "").substring(0, 28);
        String revision = String.valueOf(sub.getVersion() == null ? 0 : sub.getVersion());
        Instant occurred =
                order.getPaidAt() == null ? Instant.EPOCH : Instant.ofEpochMilli(order.getPaidAt());
        var payload = new LinkedHashMap<String, Object>();
        payload.put("scene", "ORDER_PAID");
        payload.put("payloadSchemaVersion", 1);
        payload.put(
                "store",
                Map.of(
                        "name",
                        sub.getEntityName() == null ? sub.getEntityNo() : sub.getEntityName(),
                        "timezone",
                        "Asia/Shanghai"));
        payload.put(
                "source",
                Map.of(
                        "type",
                        "SUB_ORDER",
                        "no",
                        subNo,
                        "factNo",
                        factNo,
                        "revision",
                        revision,
                        "occurredAt",
                        occurred.toString()));
        payload.put("currency", currency);
        var fields = new LinkedHashMap<String, Object>();
        fields.put("orderNo", orderNo);
        fields.put(
                "orderCreatedAt",
                order.getCreatedAt() == null
                        ? null
                        : order.getCreatedAt().toInstant(ZoneOffset.UTC).toString());
        fields.put("paidAt", occurred.toString());
        fields.put("fulfillmentLabel", sub.getFulfillment() == null ? "" : sub.getFulfillment());
        fields.put("pickupCode", sub.getVerifyCode());
        fields.put("goodsAmount", money(goods, currency, scale));
        fields.put("discountAmount", money(discount, currency, scale));
        fields.put("freightAmount", money(freight, currency, scale));
        fields.put("paidAmount", money(paid, currency, scale));
        fields.put("paymentNo", identity.startsWith("NO_CASH:") ? null : confirmed.tradeNo());
        fields.put("orderRemark", sub.getRemark());
        var rows = new ArrayList<Map<String, Object>>();
        BigInteger qty = BigInteger.ZERO, lineTotal = BigInteger.ZERO;
        for (var line : lines) {
            if (line.getQty() == null || line.getAmount() == null || line.getTitle() == null) {
                diagnostics.add("print.sourceLineIncomplete");
                continue;
            }
            qty = qty.add(BigInteger.valueOf(line.getQty()));
            lineTotal = lineTotal.add(BigInteger.valueOf(line.getAmount()));
            var row = new LinkedHashMap<String, Object>();
            row.put("lineRef", String.valueOf(line.getId()));
            row.put("title", line.getTitle());
            row.put("variant", line.getSpec());
            row.put("quantity", String.valueOf(line.getQty()));
            row.put("unit", "");
            row.put("lineAmount", money(line.getAmount(), currency, scale));
            rows.add(row);
        }
        if (goods != null && !lineTotal.equals(BigInteger.valueOf(goods)))
            diagnostics.add("print.sourceGoodsMismatch");
        fields.put("goodsQuantity", qty.toString());
        payload.put("fields", fields);
        payload.put("lines", rows);
        var payment = new LinkedHashMap<String, Object>();
        payment.put("method", identity.startsWith("NO_CASH:") ? "NO_CASH" : confirmed.channel());
        payment.put("label", identity.startsWith("NO_CASH:") ? "免支付" : confirmed.channel());
        payment.put("amount", money(paid, currency, scale));
        if (!identity.startsWith("NO_CASH:")) payment.put("tradeNo", confirmed.tradeNo());
        payload.put("payments", List.of(payment));
        var f = new BizPrintFact();
        f.setTenantNo(tenant);
        f.setEntityNo(sub.getEntityNo());
        f.setStoreNo(store);
        f.setPrintFactNo(factNo);
        f.setPayGroupNo(orderNo);
        f.setStoreOrderNo(subNo);
        f.setSourceType(PrintFactSourceTypes.ORDER);
        f.setSourceNo(subNo);
        f.setSourceFactKey(PrintHashes.sha256(identity + ":" + subNo));
        f.setReceiptIntentKey(PrintHashes.sha256("RECEIPT:" + identity + ":" + subNo));
        f.setBizRevision(revision);
        f.setScene("ORDER_PAID");
        f.setTriggerType("ORDER_PAYMENT_CONFIRMED");
        f.setPayloadSchemaVersion(1);
        f.setSourceOccurredAt(LocalDateTime.ofInstant(occurred, ZoneOffset.UTC));
        f.setSnapshot(json.writeValueAsString(sorted(json.valueToTree(payload))));
        f.setSnapshotHash(PrintHashes.sha256(f.getSnapshot()));
        f.setPrintability(diagnostics.isEmpty() ? "READY" : "BLOCKED");
        f.setBlockCode(diagnostics.isEmpty() ? null : diagnostics.getFirst());
        f.setDiagnostics(json.writeValueAsString(diagnostics.stream().distinct().toList()));
        f.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        f.setUpdatedAt(f.getCreatedAt());
        return f;
    }

    /** 柜台收银的一笔收款：现金或门店收款码／付款链接。 */
    public record CashierTender(String method, String label, long amountMinor, String tradeNo) {}

    /**
     * 门店零售单（POS）付清时的收银小票（G1）。应收取订单实付，已收与顾客交付取各笔收款加总，找零为两者之差；
     * 现金实交额 App 不上报，所以「顾客交付」就是记下的收款合计。
     */
    public BizPrintFact captureCashierReceipt(
            String orderNo, String subNo, long receivableMinor, List<CashierTender> tenders, Instant occurred) {
        var c = load(orderNo, subNo);
        long paid = 0;
        for (var t : tenders) paid = Math.addExact(paid, t.amountMinor());
        if (tenders.isEmpty()) c.diagnostics.add("print.sourcePaymentEvidenceMissing");
        var fields = new LinkedHashMap<String, Object>();
        fields.put("orderNo", orderNo);
        fields.put("paidAt", occurred.toString());
        fields.put("receivableAmount", money(receivableMinor, c.currency, c.scale));
        fields.put("paidAmount", money(paid, c.currency, c.scale));
        fields.put("tenderedAmount", money(paid, c.currency, c.scale));
        fields.put("changeAmount", money(Math.max(0, paid - receivableMinor), c.currency, c.scale));
        fields.put("goodsQuantity", c.quantity.toString());
        var payments = new ArrayList<Map<String, Object>>();
        for (var t : tenders) {
            var payment = new LinkedHashMap<String, Object>();
            payment.put("method", t.method());
            payment.put("label", t.label());
            payment.put("amount", money(t.amountMinor(), c.currency, c.scale));
            if (t.tradeNo() != null) payment.put("tradeNo", t.tradeNo());
            payments.add(payment);
        }
        return finish(c, "CASHIER_RECEIPT", "POS_SETTLEMENT_CONFIRMED", "CASHIER:" + subNo, occurred,
                fields, c.saleLines, payments);
    }

    /** 商家「开始备货」时的拣货单（G3）：一张子单一张，不分拣货区。 */
    public BizPrintFact capturePicking(String orderNo, String subNo, Instant occurred) {
        var c = load(orderNo, subNo);
        var fields = new LinkedHashMap<String, Object>();
        fields.put("orderNo", orderNo);
        fields.put("pickingNo", subNo);
        fields.put("zoneName", "全部");
        fields.put("fulfillmentLabel", c.sub.getFulfillment() == null ? "" : c.sub.getFulfillment());
        fields.put("orderRemark", c.sub.getRemark());
        return finish(c, "PICKING", "PICKING_RELEASED", "PICKING:" + subNo, occurred, fields, c.workLines, null);
    }

    /** 商家自配送（MERCHANT_DELIVERY）发货时的配送交接单（G3）：收件人与电话打码，地址只留前 40 字。 */
    public BizPrintFact captureDeliveryHandover(String orderNo, String subNo, String deliveryNo, Instant occurred) {
        var c = load(orderNo, subNo);
        if (c.sub.getReceiverName() == null || c.sub.getReceiverPhone() == null || c.sub.getReceiverAddress() == null)
            c.diagnostics.add("print.sourceRecipientMissing");
        var fields = new LinkedHashMap<String, Object>();
        fields.put("orderNo", orderNo);
        fields.put("deliveryNo", deliveryNo == null || deliveryNo.isBlank() ? subNo : deliveryNo);
        fields.put("packageCount", "1");
        fields.put("recipientDisplay", maskName(c.sub.getReceiverName()));
        fields.put("maskedPhone", maskPhone(c.sub.getReceiverPhone()));
        String address = c.sub.getReceiverAddress() == null ? "" : c.sub.getReceiverAddress();
        fields.put("addressSummary", address.length() > 40 ? address.substring(0, 40) : address);
        fields.put("orderRemark", c.sub.getRemark());
        return finish(c, "DELIVERY_HANDOVER", "DELIVERY_HANDOVER_RELEASED", "DELIVERY:" + subNo, occurred,
                fields, c.workLines, null);
    }

    private static String maskName(String name) {
        if (name == null || name.isBlank()) return "";
        int first = name.codePointAt(0);
        return new String(Character.toChars(first)) + "**";
    }

    private static String maskPhone(String phone) {
        if (phone == null || phone.isBlank()) return "";
        String p = phone.trim();
        if (p.length() <= 4) return "****";
        return p.substring(0, Math.min(3, p.length() - 4)) + "****" + p.substring(p.length() - 4);
    }

    private static final class Source {
        OrdOrder order;
        OrdSubOrder sub;
        String tenant;
        String store;
        String currency;
        int scale = 2;
        BigInteger quantity = BigInteger.ZERO;
        final List<String> diagnostics = new ArrayList<>();
        final List<Map<String, Object>> saleLines = new ArrayList<>();
        final List<Map<String, Object>> workLines = new ArrayList<>();
    }

    private Source load(String orderNo, String subNo) {
        var c = new Source();
        // 门店零售单传门店订单号，商城单传合并支付单号；币别读门店订单（旧单退回合并支付单）
        c.sub = subs.selectOne(new QueryWrapper<OrdSubOrder>().eq("store_order_no", subNo)
                .and(w -> w.eq("pay_group_no", orderNo).or().eq("store_order_no", orderNo)));
        c.order = c.sub == null || c.sub.getPayGroupNo() == null ? null
                : orders.selectOne(new QueryWrapper<OrdOrder>().eq("pay_group_no", c.sub.getPayGroupNo()));
        if (c.sub == null || (c.sub.getPayGroupNo() != null && c.order == null)) {
            throw new IllegalStateException("Print source order missing");
        }
        if (c.sub.getEntityNo() == null) throw new IllegalStateException("Print source suborder has no entity");
        String tenantNo = c.sub.getTenantNo() != null ? c.sub.getTenantNo() : c.order == null ? null : c.order.getTenantNo();
        c.tenant = tenantNo == null ? "MAIN" : tenantNo;
        c.store = c.sub.getStoreNo() == null || c.sub.getStoreNo().isBlank() ? "UNASSIGNED" : c.sub.getStoreNo();
        if (c.store.equals("UNASSIGNED")) c.diagnostics.add("print.sourceStoreMissing");
        c.currency = c.sub.getCurrency() != null ? c.sub.getCurrency() : c.order == null ? null : c.order.getCurrency();
        try {
            c.scale = Currency.getInstance(c.currency).getDefaultFractionDigits();
            if (c.scale < 0) throw new IllegalArgumentException();
        } catch (Exception e) {
            c.diagnostics.add("print.sourceCurrencyMissing");
            c.currency = c.currency == null ? "" : c.currency;
            c.scale = 2;
        }
        var lines = items.selectList(new QueryWrapper<OrdItem>().eq("store_order_no", subNo).orderByAsc("id"));
        if (lines.isEmpty() || lines.size() > 500) c.diagnostics.add("print.sourceLinesInvalid");
        for (var line : lines) {
            if (line.getQty() == null || line.getAmount() == null || line.getTitle() == null) {
                c.diagnostics.add("print.sourceLineIncomplete");
                continue;
            }
            c.quantity = c.quantity.add(BigInteger.valueOf(line.getQty()));
            var sale = new LinkedHashMap<String, Object>();
            sale.put("lineRef", String.valueOf(line.getId()));
            sale.put("title", line.getTitle());
            sale.put("variant", line.getSpec());
            sale.put("quantity", String.valueOf(line.getQty()));
            sale.put("unit", "");
            sale.put("lineAmount", money(line.getAmount(), c.currency, c.scale));
            c.saleLines.add(sale);
            // 拣货、交接只管还要交的；退完的行不列
            if (line.remainingQty() == 0) continue;
            var work = new LinkedHashMap<String, Object>();
            work.put("lineRef", String.valueOf(line.getId()));
            work.put("title", line.getTitle());
            work.put("variant", line.getSpec());
            work.put("quantity", String.valueOf(line.remainingQty()));
            work.put("unit", "");
            work.put("location", "");
            c.workLines.add(work);
        }
        return c;
    }

    private BizPrintFact finish(Source c, String scene, String trigger, String identity, Instant occurred,
            Map<String, Object> fields, List<Map<String, Object>> lines, List<Map<String, Object>> payments) {
        String subNo = c.sub.getStoreOrderNo();
        String factNo = "OF" + UUID.randomUUID().toString().replace("-", "").substring(0, 28);
        String revision = String.valueOf(c.sub.getVersion() == null ? 0 : c.sub.getVersion());
        var payload = new LinkedHashMap<String, Object>();
        payload.put("scene", scene);
        payload.put("payloadSchemaVersion", 1);
        payload.put("store", Map.of("name", c.sub.getEntityName() == null ? c.sub.getEntityNo() : c.sub.getEntityName(),
                "timezone", "Asia/Shanghai"));
        payload.put("source", Map.of("type", "SUB_ORDER", "no", subNo, "factNo", factNo, "revision", revision,
                "occurredAt", occurred.toString()));
        payload.put("currency", c.currency);
        payload.put("fields", fields);
        payload.put("lines", lines);
        if (payments != null) payload.put("payments", payments);
        var f = new BizPrintFact();
        f.setTenantNo(c.tenant);
        f.setEntityNo(c.sub.getEntityNo());
        f.setStoreNo(c.store);
        f.setPrintFactNo(factNo);
        f.setPayGroupNo(c.sub.getPayGroupNo());
        f.setStoreOrderNo(subNo);
        f.setSourceType(PrintFactSourceTypes.ORDER);
        f.setSourceNo(subNo);
        f.setSourceFactKey(PrintHashes.sha256(identity));
        f.setReceiptIntentKey(PrintHashes.sha256("RECEIPT:" + identity));
        f.setBizRevision(revision);
        f.setScene(scene);
        f.setTriggerType(trigger);
        f.setPayloadSchemaVersion(1);
        f.setSourceOccurredAt(LocalDateTime.ofInstant(occurred, ZoneOffset.UTC));
        f.setSnapshot(json.writeValueAsString(sorted(json.valueToTree(payload))));
        f.setSnapshotHash(PrintHashes.sha256(f.getSnapshot()));
        var diagnostics = c.diagnostics.stream().distinct().toList();
        f.setPrintability(diagnostics.isEmpty() ? "READY" : "BLOCKED");
        f.setBlockCode(diagnostics.isEmpty() ? null : diagnostics.getFirst());
        f.setDiagnostics(json.writeValueAsString(diagnostics));
        f.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        f.setUpdatedAt(f.getCreatedAt());
        return f;
    }

    private Object money(Long minor, String currency, int scale) {
        if (minor == null) return null;
        return Map.of("minor", minor.toString(), "currency", currency, "scale", scale);
    }

    private JsonNode sorted(JsonNode n) {
        if (n.isObject()) {
            var out = json.createObjectNode();
            var keys = new TreeSet<String>();
            n.propertyNames().forEach(keys::add);
            for (var key : keys) out.set(key, sorted(n.get(key)));
            return out;
        }
        if (n.isArray()) {
            var out = json.createArrayNode();
            n.forEach(v -> out.add(sorted(v)));
            return out;
        }
        return n;
    }
}
