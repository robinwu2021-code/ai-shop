package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.codec.Digests;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.trade.mapper.PosHoldMapper;
import ai.neargo.shop.trade.mapper.PosHoldMapper.Row;
import ai.neargo.shop.trade.order.service.create.CheckoutDigests;
import ai.neargo.shop.trade.service.OfflineRecordService;
import ai.neargo.shop.trade.service.PosHoldRefusal;
import ai.neargo.shop.trade.service.PosHoldService;
import ai.neargo.shop.trade.service.PosHoldStatus;
import ai.neargo.shop.trade.service.StoreOrderService;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
@Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
public class PosHoldServiceImpl implements PosHoldService {
    private static final int SHORT_NO_LENGTH = 4;

    private final PosHoldMapper holds;
    private final GoodsQueryPort goods;
    private final StoreOrderService orders;
    private final OfflineRecordService records;
    private final ObjectMapper json;
    private final MerchantQueryPort merchants;

    public PosHoldServiceImpl(PosHoldMapper holds, GoodsQueryPort goods, StoreOrderService orders,
                              OfflineRecordService records, ObjectMapper json, MerchantQueryPort merchants) {
        this.holds = holds;
        this.goods = goods;
        this.orders = orders;
        this.records = records;
        this.json = json;
        this.merchants = merchants;
    }

    @Override
    public Ticket park(Counter c, String key, String currency, List<Item> items) {
        var ids = items.stream().map(Item::skuNo).distinct().toList();
        if (ids.size() != items.size()) throw BizException.of(ErrorCode.BAD_REQUEST);
        String no = "H" + Digests.sha256Hex(c.actor() + ":" + key).substring(0, 32);
        String hash = CheckoutDigests.hash(json, List.of(currency, items));
        var prior = holds.find(c, no);
        if (prior != null) {
            if (!hash.equals(prior.requestHash()) || prior.live() != 1) throw BizException.of(ErrorCode.CONFLICT);
            return ticket(c, prior);
        }
        var prices = goods.snapshot(ids, Map.of(c.entity(), c.store()));
        var lines = items.stream().map(i -> {
            var sku = prices.get(i.skuNo());
            if (sku == null || !c.entity().equals(sku.merchantNo())
                    || sku.storeNo() != null && !c.store().equals(sku.storeNo())) throw BizException.of(ErrorCode.NOT_FOUND);
            if (!sku.onSale() || sku.price() != i.unitPriceMinor() || sku.available() < i.quantity()) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
            return new Line(i.skuNo(), sku.title(), i.quantity(), sku.price());
        }).toList();
        long total = lines.stream().mapToLong(l -> Math.multiplyExact(l.quantity(), l.unitPriceMinor())).reduce(0L, Math::addExact);
        if (total <= 0 || total > 99_999_999_999L) throw BizException.of(ErrorCode.BAD_REQUEST);
        holds.insert(c, no, hash, currency, total, json.writeValueAsString(lines));
        Row row = lock(c, no);
        if (!hash.equals(row.requestHash()) || row.live() != 1) throw BizException.of(ErrorCode.CONFLICT);
        return ticket(c, row);
    }

    @Override
    public List<Ticket> list(Counter c) {
        var rows = holds.list(c);
        var names = names(c, rows);
        return rows.stream().map(r -> ticket(r, names)).toList();
    }

    private Row lock(Counter c, String no) {
        Row found = holds.lock(c, no);
        if (found == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return found;
    }

    private Ticket ticket(Counter c, Row r) {
        return ticket(r, names(c, List.of(r)));
    }

    private Ticket ticket(Row r, Map<String, String> names) {
        return new Ticket(r.holdNo(), r.currency(), r.amountMinor(), lines(r), r.status(),
                Instant.ofEpochMilli(r.expiresAtMs()), r.leaseEndMs() == null ? null : Instant.ofEpochMilli(r.leaseEndMs()),
                r.createdBy(), names.get(r.createdBy()), Instant.ofEpochMilli(r.createdAtMs()), shortNo(r.holdNo()));
    }

    private List<Line> lines(Row r) {
        return List.of(json.readValue(r.items(), Line[].class));
    }

    /** 挂单的人 → 店里的显示名；挂单只在本店看，所以都是同一个主体的人 */
    private Map<String, String> names(Counter c, List<Row> rows) {
        var actors = rows.stream().map(Row::createdBy).filter(Objects::nonNull).collect(Collectors.toSet());
        return actors.isEmpty() ? Map.of() : merchants.staffDisplayNames(c.entity(), actors);
    }

    private static String shortNo(String holdNo) {
        return holdNo.substring(Math.max(0, holdNo.length() - SHORT_NO_LENGTH)).toUpperCase(Locale.ROOT);
    }

    @Override
    public Ticket claim(Counter c, String no, String token) {
        String hash = Digests.sha256Hex(token);
        Row r = lock(c, no);
        if (PosHoldStatus.OPEN.equals(r.status())) {
            holds.claim(c, no, hash);
            r = lock(c, no);   // 没领到的原因也从这一行看
        }
        checkLease(r, c, hash, active(r));
        return ticket(c, r);
    }

    private boolean active(Row r) {
        return PosHoldStatus.CLAIMED.equals(r.status()) && r.live() == 1 && r.leased() == 1;
    }

    public static void checkLease(Row r, Counter c, String hash, boolean valid) {
        if (!valid || !c.actor().equals(r.cashierNo()) || !hash.equals(r.claimHash())) {
            throw refused(r);
        }
    }

    /** 按这一行此刻的样子说明为什么认领不算数；次序就是优先级 */
    private static BizDetailedException refused(Row r) {
        String reason;
        if (PosHoldStatus.ORDERED.equals(r.status()) || PosHoldStatus.PAID.equals(r.status())) {
            reason = PosHoldRefusal.SETTLED;
        } else if (r.live() != 1) {
            reason = PosHoldRefusal.HOLD_EXPIRED;
        } else if (PosHoldStatus.CLAIMED.equals(r.status()) && r.leased() == 1) {
            reason = PosHoldRefusal.TAKEN;
        } else {
            reason = PosHoldRefusal.LEASE_EXPIRED;
        }
        return new BizDetailedException(ErrorCode.CONFLICT, Map.of(PosHoldRefusal.REASON, reason));
    }

    @Override
    public void release(Counter c, String no, String token) {
        if (holds.release(c, no, Digests.sha256Hex(token)) == 1) return;
        Row r = holds.lock(c, no);
        throw r == null ? BizException.of(ErrorCode.CONFLICT) : refused(r);
    }

    @Override
    public Claimed claimed(Counter c, String no, String token, String currency) {
        Row r = holds.find(c, no);
        if (r == null) throw BizException.of(ErrorCode.NOT_FOUND);
        String hash = Digests.sha256Hex(token);
        checkLease(r, c, hash, active(r));
        if (!r.currency().equals(currency)) throw BizException.of(ErrorCode.CONFLICT);
        return new Claimed(new Claim(no, hash), lines(r));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER, propagation = Propagation.NEVER)
    public StoreOrderService.StoreSaleView order(StoreOrderService.Scope scope, Claim claim,
                                                 StoreOrderService.CreateCmd cmd) {
        var c = new Counter(scope.entityNo(), scope.storeNo(), scope.operatorNo());
        try {
            return orders.withHeldSale(scope, cmd, create -> {
                // 先锁挂单行：并发的确认、旧现金入口都在这里排队
                Row current = lock(c, claim.holdNo());
                boolean ordered = PosHoldStatus.ORDERED.equals(current.status());
                checkLease(current, c, claim.claimHash(), ordered || active(current));
                if (ordered) {
                    var made = orders.get(scope, current.storeOrderNo());
                    if (!made.clientOrderNo().equals(cmd.clientOrderNo())) throw refused(current);
                    return made;
                }
                var order = create.get();
                if (holds.ordered(c, claim.holdNo(), claim.claimHash(), order.storeOrderNo()) != 1) {
                    throw refused(lock(c, claim.holdNo()));
                }
                return order;
            });
        } catch (DuplicateKeyException used) {
            // 这个 clientOrderNo 已经是另一张单：挂单没卖掉，不能把那张单当成它的
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER, propagation = Propagation.NEVER)
    public Receipt pay(Counter c, String no, String token, long amount, String currency) {
        Row prior = holds.find(c, no);
        if (prior == null) throw BizException.of(ErrorCode.NOT_FOUND);
        String hash = Digests.sha256Hex(token);
        validatePayment(c, prior, hash, amount, currency);
        if (PosHoldStatus.PAID.equals(prior.status())) return new Receipt(prior.storeOrderNo(), prior.recordNo(), amount);
        var lines = lines(prior).stream().map(l -> new StoreOrderService.LineCmd("SKU", l.skuNo(),
                l.quantity(), l.unitPriceMinor(), null, null, null)).toList();
        var scope = new StoreOrderService.Scope(c.entity(), c.store(), c.actor(), false, false);
        String client = "POS-" + no;
        var cmd = new StoreOrderService.CreateCmd("order-" + client, client,
                "POS", currency, lines, List.of(), null, null);
        return orders.withHeldSale(scope, cmd, create -> {
            Row current = lock(c, no);
            validatePayment(c, current, hash, amount, currency);
            if (PosHoldStatus.PAID.equals(current.status())) return new Receipt(current.storeOrderNo(), current.recordNo(), amount);
            var order = create.get();
            if (order.totalMinor() != amount || order.paidMinor() != 0) throw BizException.of(ErrorCode.CONFLICT);
            String sale = order.storeOrderNo();
            var record = records.record(new OfflineRecordService.Scope(c.entity(), c.store(), c.actor()),
                    new OfflineRecordService.RecordCmd("cash-" + client, amount, currency, "CASH", sale, null, no, null));
            if (holds.finish(c, no, hash, sale, record.recordNo()) != 1) throw refused(lock(c, no));
            return new Receipt(sale, record.recordNo(), amount);
        });
    }

    private void validatePayment(Counter c, Row r, String hash, long amount, String currency) {
        checkLease(r, c, hash, PosHoldStatus.PAID.equals(r.status()) || active(r));
        if (!r.currency().equals(currency) || r.amountMinor() != amount) throw BizException.of(ErrorCode.CONFLICT);
    }
}
