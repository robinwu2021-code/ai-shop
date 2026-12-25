package ai.neargo.shop.food.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.event.outbox.PublishOptions;
import ai.neargo.shop.food.dto.SalesRestrictionReq;
import ai.neargo.shop.food.dto.SalesRestrictionQuery;
import ai.neargo.shop.food.dto.SalesRestrictionVO;
import ai.neargo.shop.food.dto.SalesRestrictionEvaluationVO;
import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.service.support.ConfigReceipts;
import ai.neargo.shop.food.service.support.OwnQuotaClaims;
import ai.neargo.shop.food.entity.FnbStorePolicy;
import ai.neargo.shop.food.mapper.FoodMappers.StorePolicyMapper;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import ai.neargo.shop.food.policy.MenuDefinitionPolicy;
import ai.neargo.shop.food.policy.SalesRestrictionPolicy;
import ai.neargo.shop.food.service.SalesRestrictionService;
import ai.neargo.shop.food.spi.FoodSalesRestrictionChanged;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import ai.neargo.shop.spi.product.industry.SalesQuotaPort;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Manages local restrictions on their own rows (the industry store policy is only read, TDD §8-Q3 A); no physical inventory or quota claims. */
public class SalesRestrictionServiceImpl implements SalesRestrictionService {
    private final SalesQuotaPort rows;
    private final StorePolicyMapper policies;
    private final ConfigReceipts actions;
    private final RequestIdempotencyPort idem;
    private final ObjectMapper json;
    private final Clock clock;
    private final GoodsCatalogQueryPort goods;
    private final OutboxPublisher publisher;
    private final TransactionTemplate write;
    private final TransactionTemplate read;

    public SalesRestrictionServiceImpl(SalesQuotaPort rows, StorePolicyMapper policies, ConfigReceipts actions,
            RequestIdempotencyPort idem, ObjectMapper json, PlatformTransactionManager manager,
            Clock clock, GoodsCatalogQueryPort goods, OutboxPublisher publisher) {
        this.rows = rows; this.policies = policies; this.actions = actions; this.idem = idem;
        this.json = json; this.clock = clock; this.goods = goods; this.publisher = publisher;
        write = new TransactionTemplate(manager);
        write.setIsolationLevel(TransactionDefinition.ISOLATION_SERIALIZABLE);
        read = new TransactionTemplate(manager); read.setReadOnly(true);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    @Override public SalesRestrictionVO manage(String entity, String store, String actor,
            SalesRestrictionReq req, String key) {
        context(entity, store); MenuDefinitionPolicy.key(actor); SalesRestrictionPolicy.command(req);
        if (key == null || key.isBlank() || key.length() > 128) throw BizException.of(ErrorCode.BAD_REQUEST);
        String scope = FoodCommandFingerprint.scope("SALES_RESTRICTION", entity, store);
        String hash = FoodCommandFingerprint.hash("sales-restriction:v1", json.writeValueAsString(req));
        var replay = DataScopeContext.executeWithoutScope(() -> read.execute(tx ->
                idem.findCompleted(key, scope, actor, hash, SalesRestrictionVO.class)));
        if (replay.isPresent()) return replay.get();
        // Original product identity is looked up outside the local transaction; never a stock read.
        if (!"CLEAR".equals(req.mode())) {
            var fact = goods.getSku(entity, store, req.skuNo());
            if (fact == null || !entity.equals(fact.entityNo()) || !store.equals(fact.storeNo())
                    || !req.skuNo().equals(fact.skuNo()) || fact.version() < 0) {
                throw BizException.of(ErrorCode.NOT_FOUND);
            }
        }
        try {
            return DataScopeContext.executeWithoutScope(() -> write.execute(tx ->
                    idem.execute(key, scope, actor, hash, SalesRestrictionVO.class, () -> {
                        var policy = storePolicy(entity, store);
                        var now = now();
                        if ("CLEAR".equals(req.mode())) {
                            var row = rows.lockRestriction(entity, store, req.restrictionNo());
                            if (row == null || !req.skuNo().equals(row.skuNo())) {
                                throw BizException.of(ErrorCode.NOT_FOUND);
                            }
                            if (!Objects.equals(row.version(), req.version()) || !"ACTIVE".equals(row.status())
                                    || req.orderSource() != null && !req.orderSource().equals(row.orderSource())
                                    || req.fulfillment() != null && !req.fulfillment().equals(row.fulfillment())) {
                                throw BizException.of(ErrorCode.CONFLICT);
                            }
                            var before = view(row, now);
                            if (!rows.clear(row, req.reason(), now, actor)) throw BizException.of(ErrorCode.CONFLICT);
                            var after = view(rows.lockRestriction(entity, store, req.restrictionNo()), now);
                            record(entity, store, actor, key, "CLEAR", before, after);
                            return after;
                        }
                        var start = req.startsAt() == null ? now : utc(req.startsAt());
                        var expiry = utc(req.expiresAt());
                        if (req.businessDate() != null) {
                            if (policy.getCutoverMinute() == null || policy.getCutoverMinute() < 0
                                    || policy.getCutoverMinute() > 1439 || policy.getTimezone() == null
                                    || !ZoneId.getAvailableZoneIds().contains(policy.getTimezone())) {
                                throw BizException.of(ErrorCode.CONFLICT);
                            }
                            var zone = ZoneId.of(policy.getTimezone());
                            var from = LocalDateTime.ofInstant(req.businessDate().atStartOfDay()
                                    .plusMinutes(policy.getCutoverMinute()).atZone(zone).toInstant(), ZoneOffset.UTC);
                            var until = LocalDateTime.ofInstant(req.businessDate().plusDays(1).atStartOfDay()
                                    .plusMinutes(policy.getCutoverMinute()).atZone(zone).toInstant(), ZoneOffset.UTC);
                            start = req.startsAt() == null ? from : utc(req.startsAt());
                            expiry = req.expiresAt() == null ? until : utc(req.expiresAt());
                            if (start.isBefore(from) || !start.isBefore(until) || expiry.isAfter(until)) {
                                throw BizException.of(ErrorCode.BAD_REQUEST);
                            }
                        }
                        if (expiry != null && !expiry.isAfter(start)) {
                            throw BizException.of(ErrorCode.BAD_REQUEST);
                        }
                        for (var row : rows.uncleared(entity, store, List.of(req.skuNo()), true)) {
                            if (req.mode().equals(row.mode()) && overlap(row.orderSource(), req.orderSource())
                                    && overlap(row.fulfillment(), req.fulfillment())
                                    && (row.expiresAt() == null || row.expiresAt().isAfter(start))
                                    && (expiry == null || expiry.isAfter(row.startsAt()))) {
                                throw BizException.of(ErrorCode.CONFLICT);
                            }
                        }
                        var row = new SalesQuotaPort.Restriction(entity, BizKey.next("FSRS"), store, req.skuNo(),
                                req.mode(), req.businessDate(), req.quota(), BigDecimal.ZERO, BigDecimal.ZERO, start,
                                expiry, SalesQuotaPort.ACTIVE, req.reason(), req.orderSource(), req.fulfillment(), 0);
                        rows.insert(row);
                        var after = view(row, now); record(entity, store, actor, key, "CREATE", null, after);
                        return after;
                    })));
        } catch (ConcurrencyFailureException | DuplicateKeyException conflict) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    @Override public PageData<SalesRestrictionVO> list(String entity, String store, SalesRestrictionQuery query) {
        context(entity, store); SalesRestrictionPolicy.query(query);
        int page = query == null || query.page() == null ? 1 : query.page();
        int size = query == null || query.size() == null ? 20 : query.size();
        return DataScopeContext.executeWithoutScope(() -> read.execute(tx -> {
            var now = now();
            var result = rows.page(entity, store, query == null ? null : query.skuNo(),
                    query == null ? null : query.status(), now, page, size);
            return PageData.of(result.rows().stream().map(r -> view(r, now)).toList(), result.total(), page, size);
        }));
    }

    @Override public SalesRestrictionEvaluationVO evaluate(String entity, String store, String sku,
            String source, String fulfillment) {
        return evaluateAll(entity, store, List.of(sku), source, fulfillment).get(sku);
    }

    @Override public Map<String, SalesRestrictionEvaluationVO> evaluateAll(String entity, String store,
            Collection<String> skus, String source, String fulfillment) {
        context(entity, store); skus.forEach(MenuDefinitionPolicy::key); MenuDefinitionPolicy.key(source);
        MenuDefinitionPolicy.key(fulfillment);
        SalesRestrictionPolicy.scope(source, fulfillment);
        if (skus.isEmpty()) return Map.of();
        return DataScopeContext.executeWithoutScope(() -> read.execute(tx -> {
            var now = now();
            var bySku = rows.uncleared(entity, store, skus, false).stream()
                    .filter(r -> !r.startsAt().isAfter(now) && (r.expiresAt() == null || r.expiresAt().isAfter(now))
                            && overlap(r.orderSource(), source) && overlap(r.fulfillment(), fulfillment))
                    .map(r -> view(OwnQuotaClaims.before(r), now))
                    .collect(Collectors.groupingBy(SalesRestrictionVO::skuNo));
            var result = new HashMap<String, SalesRestrictionEvaluationVO>();
            for (String sku : skus) result.put(sku, evaluation(bySku.getOrDefault(sku, List.of()), now));
            return result;
        }));
    }

    private static SalesRestrictionEvaluationVO evaluation(List<SalesRestrictionVO> selected, LocalDateTime now) {
        BigDecimal remaining = null; boolean blocked = false;
        for (var r : selected) {
            if ("SOLD_OUT".equals(r.mode())) blocked = true;
            else {
                var available = r.quota().subtract(r.reservedQty()).subtract(r.consumedQty());
                remaining = remaining == null ? available : remaining.min(available);
                if (available.signum() == 0) blocked = true;
            }
        }
        return new SalesRestrictionEvaluationVO(blocked, remaining, false, now.toInstant(ZoneOffset.UTC), selected);
    }
    private FnbStorePolicy storePolicy(String entity, String store) {
        // 门店策略在行业库，订单侧（主库事务）只读不锁（TDD-餐饮域迁移新库 §8-Q3 方案 A）：
        // 限量靠限售规则行与认领行的锁串行，策略按读到的版本落地。
        var policy = policies.current(entity, store);
        if (policy == null) throw BizException.of(ErrorCode.CONFLICT);
        return policy;
    }
    private SalesRestrictionVO view(SalesQuotaPort.Restriction row, LocalDateTime now) {
        var status = "ACTIVE".equals(row.status()) && row.expiresAt() != null
                && !row.expiresAt().isAfter(now) ? "EXPIRED" : row.status();
        var v = new SalesRestrictionVO(row.restrictionNo(), row.storeNo(), row.skuNo(), row.mode(),
                row.businessDate(), row.quotaQty(), row.reservedQty(), row.consumedQty(),
                row.startsAt().toInstant(ZoneOffset.UTC),
                row.expiresAt() == null ? null : row.expiresAt().toInstant(ZoneOffset.UTC),
                status, row.reason(),
                row.orderSource(), row.fulfillment(), row.version());
        if (!SalesRestrictionPolicy.valid(v, row.storeNo())) {
            throw new IllegalStateException("Invalid stored restriction");
        }
        return v;
    }
    private void record(String entity, String store, String actor, String key, String action,
            SalesRestrictionVO before, SalesRestrictionVO after) {
        var audit = new FnbOperationReceipt(); audit.setEntityNo(entity); audit.setStoreNo(store);
        audit.setOperationNo(BizKey.next("FACT")); audit.setObjectType("SALES_RESTRICTION");
        audit.setObjectNo(after.restrictionNo()); audit.setAction(action); audit.setOperatorNo(actor);
        audit.setRequestNo(FoodCommandFingerprint.hash(
                FoodCommandFingerprint.scope("SALES_RESTRICTION", entity, store), key));
        if (before != null) audit.setRequestHash(FoodCommandFingerprint.hash(json.writeValueAsString(before)));
        audit.setResultHash(FoodCommandFingerprint.hash(json.writeValueAsString(after))); actions.record(audit);
        // 与写入同一事务：回滚了就没有这条，其他设备不会白刷
        publisher.publish(new FoodSalesRestrictionChanged(entity, store, after.restrictionNo(), after.skuNo(),
                after.mode(), action, after.version()),
                new PublishOptions("FOOD:RESTRICTION:" + after.restrictionNo(), 1));
    }
    private static LocalDateTime utc(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
    private static boolean overlap(String left, String right) { return left == null || right == null
            || left.equals(right); }
    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC).truncatedTo(ChronoUnit.MILLIS);
    }
    private static void context(String entity, String store) {
        MenuDefinitionPolicy.key(entity); MenuDefinitionPolicy.key(store);
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Restriction operations cannot join an existing transaction");
        }
    }
}
