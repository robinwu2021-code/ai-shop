package ai.neargo.shop.food.service.support;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbSettlement;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/**
 * 店员后付外带的三种记录（TDD-餐饮店员代下外带先付后付 §2.1），都在行业库的操作记录表：没收款先交餐、作废、已收清。
 * 调用方负责关掉数据范围过滤。
 */
public final class PickupReceipts {
    /** 没收款先交餐 */
    public static final String RELEASE = "RELEASE_UNPAID";
    /** 没收到钱，作废 */
    public static final String CANCEL = "CANCEL_UNPAID";
    /** 已收清：待收清单不用再去交易库问它 */
    public static final String COLLECTED = "COLLECTED";
    /** 作废之后，没开始做的菜已经停掉；没有这一条的由恢复任务接着停 */
    static final String KITCHEN_STOPPED = "KITCHEN_STOPPED";
    public static final String BATCH = "ORDER_BATCH";

    private final OrderBatchMapper batches;
    private final OperationReceiptMapper receipts;
    private final OrderBatchLock lock;
    private final ObjectMapper json;
    private final Clock clock;

    /** @param orderManager 批次与操作记录所在库（行业库）的事务管理器 */
    public PickupReceipts(OrderBatchMapper batches, OperationReceiptMapper receipts, ObjectMapper json, Clock clock,
            PlatformTransactionManager orderManager) {
        this.batches = batches;
        this.receipts = receipts;
        this.json = json;
        this.clock = clock;
        this.lock = new OrderBatchLock(batches, orderManager);
    }

    /** 一次放行或作废的请求；{@code reason} 已去掉首尾空白 */
    public record Request(String actor, String reason, String key) {
        public Request {
            if (reason == null || reason.isBlank() || reason.strip().length() > 255 || key == null)
                throw BizException.of(ErrorCode.BAD_REQUEST);
            reason = reason.strip();
        }
    }

    public record Entry(String operationNo, String batchNo, String operatorNo, Instant at, String reason,
            long unpaidMinor, String currency) { }

    private record Unpaid(long unpaidMinor, String currency) { }

    /** 店员后付外带：没有预点单、自取、后付，而且已受理 */
    public static boolean matches(FnbOrderBatch batch) {
        return "POSTPAY".equals(batch.getPayMode()) && "PICKUP".equals(batch.getFulfillment())
                && batch.getCheckNo() == null && "ACCEPTED".equals(batch.getStatus());
    }

    /** 本店的这一批；不是已受理的后付外带就拒绝 */
    public FnbOrderBatch takeaway(String entity, String store, String batchNo) {
        var row = batches.selectOne(Wrappers.<FnbOrderBatch>lambdaQuery()
                .eq(FnbOrderBatch::getTenantNo, "MAIN")
                .eq(FnbOrderBatch::getEntityNo, entity)
                .eq(FnbOrderBatch::getStoreNo, store)
                .eq(FnbOrderBatch::getBatchNo, batchNo));
        if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
        if (!matches(row)) throw conflict();
        return row;
    }

    public <T> T locked(FnbOrderBatch batch, Function<FnbOrderBatch, T> work) {
        return lock.hold(batch.getEntityNo(), batch.getStoreNo(), batch.getBatchNo(), null, work);
    }

    public boolean writtenOff(FnbOrderBatch batch) {
        return !writtenOff(batch.getEntityNo(), batch.getStoreNo(), List.of(batch.getBatchNo())).isEmpty();
    }

    /** 这几批里作废了的 */
    public Set<String> writtenOff(String entity, String store, Collection<String> batchNos) {
        return entries(entity, store, batchNos, CANCEL).stream().map(Entry::batchNo).collect(Collectors.toSet());
    }

    /** 同一请求做过就回那一次的；同一个键换了操作人或原因就拒绝 */
    public Entry replay(FnbOrderBatch batch, String action, Request request) {
        var row = receipts.selectOne(Wrappers.<FnbOperationReceipt>lambdaQuery()
                .eq(FnbOperationReceipt::getEntityNo, batch.getEntityNo())
                .eq(FnbOperationReceipt::getStoreNo, batch.getStoreNo())
                .eq(FnbOperationReceipt::getObjectType, BATCH)
                .eq(FnbOperationReceipt::getObjectNo, batch.getBatchNo())
                .eq(FnbOperationReceipt::getAction, action)
                .eq(FnbOperationReceipt::getRequestNo, requestNo(request)));
        if (row == null) return null;
        if (!hash(request).equals(row.getRequestHash())) throw conflict();
        return entry(row);
    }

    /** 在 {@link #locked} 里写 */
    public Entry record(FnbOrderBatch batch, String action, Request request, long unpaidMinor, String currency) {
        var row = row(batch.getEntityNo(), batch.getStoreNo(), batch.getBatchNo(), action, request.actor());
        row.setRequestNo(requestNo(request));
        row.setRequestHash(hash(request));
        row.setReason(request.reason());
        row.setResultJson(json.writeValueAsString(new Unpaid(unpaidMinor, currency)));
        if (receipts.insert(row) != 1) throw conflict();
        return entry(row);
    }

    /** 已收清；重复调用只留一行 */
    public Void collected(FnbSettlement settlement, String batchNo, String actor) {
        var known = Wrappers.<FnbOperationReceipt>lambdaQuery()
                .eq(FnbOperationReceipt::getEntityNo, settlement.getEntityNo())
                .eq(FnbOperationReceipt::getStoreNo, settlement.getStoreNo())
                .eq(FnbOperationReceipt::getObjectType, BATCH)
                .eq(FnbOperationReceipt::getObjectNo, batchNo)
                .eq(FnbOperationReceipt::getAction, COLLECTED);
        if (receipts.selectCount(known) > 0) return null;
        var row = row(settlement.getEntityNo(), settlement.getStoreNo(), batchNo, COLLECTED, actor);
        row.setRequestNo(settlement.getSettlementNo());
        try {
            receipts.insert(row);
        } catch (DuplicateKeyException already) {
            return null; // 付清通知和轮询同时到
        }
        return null;
    }

    /** 一条作废记录和它是哪家店的 */
    public record WrittenOff(String entity, String store, Entry entry) { }

    /** 作废了、菜还没停完的，旧的在前；跨店，只给恢复任务用 */
    public List<WrittenOff> stillCooking(int limit) {
        return receipts.selectList(Wrappers.<FnbOperationReceipt>lambdaQuery()
                .eq(FnbOperationReceipt::getTenantNo, "MAIN")
                .eq(FnbOperationReceipt::getObjectType, BATCH)
                .eq(FnbOperationReceipt::getAction, CANCEL)
                .notExists("SELECT 1 FROM fnb_operation_receipt s WHERE s.entity_no=fnb_operation_receipt.entity_no"
                        + " AND s.store_no=fnb_operation_receipt.store_no AND s.object_type='" + BATCH + "'"
                        + " AND s.object_no=fnb_operation_receipt.object_no AND s.deleted=0"
                        + " AND s.action='" + KITCHEN_STOPPED + "'")
                .orderByAsc(FnbOperationReceipt::getId).last("LIMIT " + limit)).stream()
                .map(row -> new WrittenOff(row.getEntityNo(), row.getStoreNo(), entry(row))).toList();
    }

    public boolean kitchenStopped(WrittenOff done) {
        return receipts.selectCount(stopped(done)) > 0;
    }

    /** 重复调用只留一行 */
    public Void recordKitchenStopped(WrittenOff done) {
        if (kitchenStopped(done)) return null;
        var row = row(done.entity(), done.store(), done.entry().batchNo(), KITCHEN_STOPPED, "SYSTEM");
        row.setRequestNo(done.entry().operationNo());
        try {
            receipts.insert(row);
        } catch (DuplicateKeyException already) {
            return null; // 作废和恢复任务同时停完
        }
        return null;
    }

    private static LambdaQueryWrapper<FnbOperationReceipt> stopped(WrittenOff done) {
        return Wrappers.<FnbOperationReceipt>lambdaQuery()
                .eq(FnbOperationReceipt::getEntityNo, done.entity())
                .eq(FnbOperationReceipt::getStoreNo, done.store())
                .eq(FnbOperationReceipt::getObjectType, BATCH)
                .eq(FnbOperationReceipt::getObjectNo, done.entry().batchNo())
                .eq(FnbOperationReceipt::getAction, KITCHEN_STOPPED);
    }

    /** 这几批没收款就交餐的记录，旧的在前 */
    public List<Entry> releases(String entity, String store, Collection<String> batchNos) {
        return entries(entity, store, batchNos, RELEASE);
    }

    /** 放行记了、零售却没让交餐：撤掉这一条，同一个请求还能再来。在 {@link #locked} 里调 */
    public void withdraw(Entry entry) {
        receipts.update(null, Wrappers.<FnbOperationReceipt>lambdaUpdate()
                .set(FnbOperationReceipt::getRequestNo, entry.operationNo())
                .set(FnbOperationReceipt::getDeleted, 1)
                .eq(FnbOperationReceipt::getOperationNo, entry.operationNo())
                .eq(FnbOperationReceipt::getAction, RELEASE));
    }

    private List<Entry> entries(String entity, String store, Collection<String> batchNos, String action) {
        if (batchNos.isEmpty()) return List.of();
        return receipts.selectList(Wrappers.<FnbOperationReceipt>lambdaQuery()
                .eq(FnbOperationReceipt::getEntityNo, entity)
                .eq(FnbOperationReceipt::getStoreNo, store)
                .eq(FnbOperationReceipt::getObjectType, BATCH)
                .in(FnbOperationReceipt::getObjectNo, batchNos)
                .eq(FnbOperationReceipt::getAction, action)
                .orderByAsc(FnbOperationReceipt::getId)).stream().map(this::entry).toList();
    }

    private FnbOperationReceipt row(String entity, String store, String batchNo, String action, String actor) {
        var row = new FnbOperationReceipt();
        var now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        row.setTenantNo("MAIN");
        row.setVersion(0L);
        row.setDeleted(0);
        row.setCreatedBy(actor);
        row.setUpdatedBy(actor);
        row.setCreatedAt(now);
        row.setUpdatedAt(now);
        row.setEntityNo(entity);
        row.setStoreNo(store);
        row.setOperationNo(BizKey.next("FACT"));
        row.setObjectType(BATCH);
        row.setObjectNo(batchNo);
        row.setAction(action);
        row.setOperatorNo(actor);
        return row;
    }

    private Entry entry(FnbOperationReceipt row) {
        var unpaid = json.readValue(row.getResultJson(), Unpaid.class);
        return new Entry(row.getOperationNo(), row.getObjectNo(), row.getOperatorNo(),
                row.getCreatedAt().toInstant(ZoneOffset.UTC), row.getReason(), unpaid.unpaidMinor(),
                unpaid.currency());
    }

    private static String requestNo(Request request) {
        return PricingSnapshotHash.of(List.of("FOOD_UNPAID_PICKUP_KEY_V1", request.key()));
    }

    private static String hash(Request request) {
        return PricingSnapshotHash.of(List.of("FOOD_UNPAID_PICKUP_REQUEST_V1", request.actor(), request.reason()));
    }

    private static BizException conflict() {
        return BizException.of(ErrorCode.CONFLICT);
    }
}
