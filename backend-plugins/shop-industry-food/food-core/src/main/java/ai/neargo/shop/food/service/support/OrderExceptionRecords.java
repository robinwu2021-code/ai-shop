package ai.neargo.shop.food.service.support;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.event.outbox.PublishOptions;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ShortageFact;
import ai.neargo.shop.food.dto.OrderExceptionContracts;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbOrderException;
import ai.neargo.shop.food.entity.FnbTableOccupancy;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderExceptionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOccupancyMapper;
import ai.neargo.shop.food.service.BusinessReturnService.Withdrawal;
import ai.neargo.shop.food.spi.FoodOrderExceptionChanged;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.Set;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * 点单异常的存取（TDD-餐饮异常处理与补做收尾 §2.1）。
 *
 * <p>有批次的，记录与处理都先锁批次，和厨房受理、退菜排同一条队：处理结果一提交，后到的受理事件或重投的停做事件就能看见。
 */
public class OrderExceptionRecords {
    /** 这两种处理之后不再送厨房：菜退掉了，或者已经用别的方式送进厨房。 */
    private static final Set<String> NOT_COOKING =
            Set.of(OrderExceptionContracts.RETURN, OrderExceptionContracts.COOKED);

    /** 核对这么久还没结论，就让平台看到。 */
    private static final Duration UNDECIDED = Duration.ofHours(24);

    private final OrderExceptionMapper exceptions;
    private final OutboxPublisher publisher;
    private final ObjectMapper json;
    private final Clock clock;
    private final OrderBatchLock lock;
    private final TransactionTemplate tx;
    private TableOccupancyMapper occupancies;

    /** @param manager 行业库的事务管理器 */
    public OrderExceptionRecords(OrderExceptionMapper exceptions, OrderBatchMapper batches, OutboxPublisher publisher,
            ObjectMapper json, Clock clock, PlatformTransactionManager manager) {
        this.exceptions = exceptions;
        this.publisher = publisher;
        this.json = json;
        this.clock = clock;
        lock = new OrderBatchLock(batches, manager);
        tx = new TransactionTemplate(manager);
    }

    /**
     * 缺货的带停做的那一行、事件原文和退不了的原因；直接退款的带金额。
     *
     * @param refundedTotal 收到这笔退款时，这张单累计已退
     * @param explainedTotal 有值表示说不清是哪一笔退款，只确定金额；累计退到这个数为止的钱都已经有着落
     * @param held 没进厨房的，店员开始转退菜之后系统不再自动送厨；只有店员选补送才解除
     * @param undone 转退菜之后又反悔的，每次一条
     * @param refundOrderNo 零售那次退款的单号，事件没带的为空
     */
    public record Detail(String foodLineNo, BigDecimal qty, String refusal, ShortageFact fact, Long refundMinor,
            String currency, String storeOrderNo, Long refundedTotal, Long explainedTotal, Boolean held,
            List<Undone> undone, String refundOrderNo) {
        public static final Detail NONE =
                new Detail(null, null, null, null, null, null, null, null, null, null, null, null);

        /** @param on 不让系统自动送厨 */
        Detail held(boolean on) {
            return new Detail(foodLineNo, qty, refusal, fact, refundMinor, currency, storeOrderNo, refundedTotal,
                    explainedTotal, on, undone, refundOrderNo);
        }

        Detail undone(Undone more) {
            var all = new ArrayList<>(undone == null ? List.<Undone>of() : undone);
            all.add(more);
            return new Detail(foodLineNo, qty, refusal, fact, refundMinor, currency, storeOrderNo, refundedTotal,
                    explainedTotal, true, all, refundOrderNo);
        }

        public static Detail shortage(ShortageFact fact, String foodLineNo, String refusal) {
            return new Detail(foodLineNo, fact.qty(), refusal, fact, null, null, null, null, null, null, null,
                    null);
        }

        /** 没送成的原因，只有错误码名 */
        public static Detail refused(String refusal) {
            return new Detail(null, null, refusal, null, null, null, null, null, null, null, null, null);
        }

        public static Detail refund(String storeOrderNo, long refundMinor, long refundedTotal, String currency,
                String refundOrderNo) {
            return new Detail(null, null, null, null, refundMinor, currency, storeOrderNo, refundedTotal, null, null,
                    null, refundOrderNo);
        }

        /** 只确定有这么多钱是直接退的 */
        public Detail unclear(long amount, long explained) {
            return new Detail(null, null, null, null, amount, currency, storeOrderNo, refundedTotal, explained, null,
                    null, null);
        }
    }

    /** 一次反悔：谁转的、谁撤回或驳回的、为什么。 */
    public record Undone(String returnNo, String turnedBy, LocalDateTime turnedAt, String turnedReason,
            boolean rejected, String undoneBy, Instant undoneAt, String undoneReason) { }

    public OrderExceptionRecords withOccupancies(TableOccupancyMapper occupancies) {
        this.occupancies = occupancies;
        return this;
    }

    public Detail detail(FnbOrderException row) {
        return json.readValue(row.getDetailJson(), Detail.class);
    }

    /** 某个批次的异常。{@code still} 在批次锁里再确认一次。同一来源已经记过就什么都不做。 */
    public boolean open(FnbOrderBatch batch, String kind, String source, Detail detail, BooleanSupplier still) {
        return open(batch, kind, source, detail, OrderExceptionContracts.OPEN, still);
    }

    /** @param status {@code CHECKING} 还分不清，先存着；{@code HANDLED} 系统已经处理好，只留记录。这两种都不提醒 */
    public boolean open(FnbOrderBatch batch, String kind, String source, Detail detail, String status,
            BooleanSupplier still) {
        var row = new FnbOrderException();
        row.setEntityNo(batch.getEntityNo());
        row.setStoreNo(batch.getStoreNo());
        row.setBatchNo(batch.getBatchNo());
        row.setCheckNo(batch.getCheckNo());
        String prepaidTable = PrepayDiningBatches.tableOf(batch);
        row.setTableNo(prepaidTable != null ? prepaidTable : seatedAt(batch.getEntityNo(), batch.getCheckNo()));
        return insert(row, kind, source, detail, status, still);
    }

    /** 说不出是哪一批的：后付整张结账单被退款。 */
    public boolean openForCheck(String entity, String store, String checkNo, String kind, String source,
            Detail detail, String status, BooleanSupplier still) {
        var row = new FnbOrderException();
        row.setEntityNo(entity);
        row.setStoreNo(store);
        row.setCheckNo(checkNo);
        row.setTableNo(seatedAt(entity, checkNo));
        return insert(row, kind, source, detail, status, still);
    }

    /** 后付单的桌记在占台上：还坐着的取最早那张，都离桌了取最后离开的那张。 */
    private String seatedAt(String entity, String checkNo) {
        if (occupancies == null || checkNo == null) return null;
        var seats = scoped(() -> occupancies.selectList(Wrappers.<FnbTableOccupancy>lambdaQuery()
                .eq(FnbTableOccupancy::getEntityNo, entity)
                .eq(FnbTableOccupancy::getCheckNo, checkNo)
                .orderByAsc(FnbTableOccupancy::getStartedAt, FnbTableOccupancy::getId)));
        return seats.stream().filter(seat -> seat.getEndedAt() == null).findFirst()
                .or(() -> seats.stream().max(Comparator.comparing(FnbTableOccupancy::getEndedAt)))
                .map(FnbTableOccupancy::getTableNo).orElse(null);
    }

    /**
     * 核对中的有了结论：给店员看，或（{@code detail} 为空）不是直接退款，不留。已经有人改过就不动。
     *
     * @param settled 没做的菜已经停好，不用给店员看
     */
    public boolean concluded(FnbOrderException row, Detail detail, boolean settled, BooleanSupplier still) {
        return hold(row, () -> {
            if (!still.getAsBoolean() || exceptions.update(null, checking(row)
                    .set(FnbOrderException::getVersion, row.getVersion() + 1)
                    .set(detail == null, FnbOrderException::getDeleted, 1)
                    .set(detail != null, FnbOrderException::getStatus,
                            settled ? OrderExceptionContracts.HANDLED : OrderExceptionContracts.OPEN)
                    .set(settled, FnbOrderException::getResolution, OrderExceptionContracts.AUTO)
                    .set(settled, FnbOrderException::getHandledBy, "SYSTEM")
                    .set(settled, FnbOrderException::getHandledAt, now())
                    .set(detail != null, FnbOrderException::getDetailJson,
                            detail == null ? null : json.writeValueAsString(detail))) != 1) return false;
            if (detail != null && !settled) publish(row, "OPENED");
            return true;
        });
    }

    /** 还分不清：排到后面，别挡住别的。 */
    public void postpone(FnbOrderException row) {
        scoped(() -> exceptions.update(null, checking(row).set(FnbOrderException::getUpdatedAt, touchedAt())));
    }

    private static LambdaUpdateWrapper<FnbOrderException> checking(FnbOrderException row) {
        return Wrappers.<FnbOrderException>lambdaUpdate()
                .eq(FnbOrderException::getId, row.getId())
                .eq(FnbOrderException::getVersion, row.getVersion())
                .eq(FnbOrderException::getStatus, OrderExceptionContracts.CHECKING);
    }

    /** 到时候该再认的直接退款，最久没看的在前。越久隔得越开：问零售会问到支付渠道。 */
    public List<FnbOrderException> checking(int limit) {
        var now = now();
        var touched = touchedAt();
        return scoped(() -> exceptions.selectList(Wrappers.<FnbOrderException>lambdaQuery()
                .eq(FnbOrderException::getStatus, OrderExceptionContracts.CHECKING)
                .and(due -> due.gt(FnbOrderException::getCreatedAt, now.minusHours(2))
                        .or(day -> day.gt(FnbOrderException::getCreatedAt, now.minus(UNDECIDED))
                                .le(FnbOrderException::getUpdatedAt, touched.minusMinutes(30)))
                        .or().le(FnbOrderException::getUpdatedAt, touched.minusHours(4)))
                .orderByAsc(FnbOrderException::getUpdatedAt).last("LIMIT " + limit)));
    }

    /** 这家店满 24 小时还没分清的直接退款。 */
    public List<FnbOrderException> undecided(String entity, String store) {
        return scoped(() -> exceptions.selectList(Wrappers.<FnbOrderException>lambdaQuery()
                .eq(FnbOrderException::getEntityNo, entity)
                .eq(FnbOrderException::getStoreNo, store)
                .eq(FnbOrderException::getStatus, OrderExceptionContracts.CHECKING)
                .le(FnbOrderException::getCreatedAt, now().minus(UNDECIDED))
                .orderByAsc(FnbOrderException::getId).last("LIMIT 100")));
    }

    private boolean insert(FnbOrderException row, String kind, String source, Detail detail, String status,
            BooleanSupplier still) {
        try {
            return hold(row, () -> {
                if (find(row.getEntityNo(), row.getStoreNo(), kind, source) != null || !still.getAsBoolean())
                    return false;
                row.setTenantNo("MAIN");
                row.setVersion(0L);
                row.setDeleted(0);
                row.setCreatedAt(now());
                row.setUpdatedAt(touchedAt());
                row.setCreatedBy("SYSTEM");
                row.setUpdatedBy("SYSTEM");
                row.setExceptionNo(BizKey.next("FEXC"));
                row.setKind(kind);
                row.setSourceNo(source);
                row.setStatus(status);
                if (OrderExceptionContracts.HANDLED.equals(status)) {
                    row.setResolution(OrderExceptionContracts.AUTO);
                    row.setHandledBy("SYSTEM");
                    row.setHandledAt(now());
                }
                row.setDetailJson(json.writeValueAsString(detail));
                exceptions.insert(row);
                if (OrderExceptionContracts.OPEN.equals(status)) publish(row, "OPENED");
                return true;
            });
        } catch (DuplicateKeyException recorded) {
            return false;
        }
    }

    /**
     * 记下处理结果并通知；已经处理过、或版本变了就回否。{@code allowed} 在批次锁里判断，回否时不改。
     */
    public boolean finish(FnbOrderException row, String resolution, String actor, String reason, String returnNo,
            BooleanSupplier allowed) {
        return hold(row, () -> {
            if (!allowed.getAsBoolean()) return false;
            if (exceptions.update(null, Wrappers.<FnbOrderException>lambdaUpdate()
                    .eq(FnbOrderException::getId, row.getId())
                    .eq(FnbOrderException::getVersion, row.getVersion())
                    .eq(FnbOrderException::getStatus, OrderExceptionContracts.OPEN)
                    .set(FnbOrderException::getStatus, OrderExceptionContracts.HANDLED)
                    .set(FnbOrderException::getResolution, resolution)
                    .set(FnbOrderException::getReturnNo, returnNo)
                    .set(FnbOrderException::getHandledBy, actor)
                    .set(FnbOrderException::getHandledAt, now())
                    .set(FnbOrderException::getHandledReason, reason)
                    .set(FnbOrderException::getUpdatedBy, actor)
                    .set(FnbOrderException::getVersion, row.getVersion() + 1)) != 1) return false;
            publish(row, "HANDLED");
            return true;
        });
    }

    /** 这批的菜已经转了退菜（或正在转、转过又反悔），或店员确认已用别的方式送厨：系统不再建出品单。 */
    public boolean notCooking(String entity, String store, String batchNo) {
        var row = overdue(entity, store, batchNo);
        return row != null && (row.getResolution() != null && NOT_COOKING.contains(row.getResolution())
                || heldBack(row));
    }

    /** 这批没进厨房的异常，没有回空。 */
    public FnbOrderException overdue(String entity, String store, String batchNo) {
        return find(entity, store, OrderExceptionContracts.KITCHEN_OVERDUE, batchNo);
    }

    private boolean heldBack(FnbOrderException row) {
        return OrderExceptionContracts.OPEN.equals(row.getStatus()) && Boolean.TRUE.equals(detail(row).held());
    }

    /** 建退菜时在批次锁里再看：店员这时改选补送的，不能再退。 */
    public boolean heldBack(String entity, String store, String batchNo) {
        var row = overdue(entity, store, batchNo);
        return row != null && heldBack(row);
    }

    /** 转退菜之前先记下不再自动送厨：建好退菜、还没记下结果就断了，迟到的受理事件也不会把菜做出来。 */
    public boolean holdBack(String entity, String store, String batchNo) {
        var row = overdue(entity, store, batchNo);
        return row != null && held(row, true, () -> true);
    }

    /** 店员选了补送厨房。{@code noReturn} 在批次锁里判断：已经转了退菜的不能又做。 */
    public boolean letCook(FnbOrderException row, BooleanSupplier noReturn) {
        return held(row, false, noReturn);
    }

    private boolean held(FnbOrderException row, boolean on, BooleanSupplier allowed) {
        return hold(row, () -> allowed.getAsBoolean() && exceptions.update(null,
                Wrappers.<FnbOrderException>lambdaUpdate()
                        .eq(FnbOrderException::getId, row.getId())
                        .eq(FnbOrderException::getVersion, row.getVersion())
                        .eq(FnbOrderException::getStatus, OrderExceptionContracts.OPEN)
                        .set(FnbOrderException::getDetailJson, json.writeValueAsString(detail(row).held(on)))) == 1);
    }

    /** 撤回、驳回之前先碰一下：中途断了，恢复任务只看最近改过的也找得到它。 */
    public void touch(FnbOrderException row) {
        scoped(() -> exceptions.update(null, Wrappers.<FnbOrderException>lambdaUpdate()
                .eq(FnbOrderException::getId, row.getId())
                .set(FnbOrderException::getUpdatedAt, touchedAt())));
    }

    /** 最近 7 天动过、已经转成退菜的，刚动过的在前。 */
    public List<FnbOrderException> turnedToReturn(int limit) {
        return scoped(() -> exceptions.selectList(Wrappers.<FnbOrderException>lambdaQuery()
                .eq(FnbOrderException::getStatus, OrderExceptionContracts.HANDLED)
                .ge(FnbOrderException::getUpdatedAt, touchedAt().minusDays(7))
                .eq(FnbOrderException::getResolution, OrderExceptionContracts.RETURN)
                .isNotNull(FnbOrderException::getReturnNo)
                .orderByDesc(FnbOrderException::getUpdatedAt).last("LIMIT " + limit)));
    }

    /** 转成的退菜撤回、驳回了：重新等店员处理并再提醒一次。已经打开过的什么都不做。 */
    public boolean reopen(FnbOrderException row, Withdrawal undone) {
        if (!OrderExceptionContracts.RETURN.equals(row.getResolution()) || !undone.returnNo().equals(row.getReturnNo()))
            return false;
        var detail = detail(row).undone(new Undone(row.getReturnNo(), row.getHandledBy(), row.getHandledAt(),
                row.getHandledReason(), undone.rejected(), undone.actorNo(), undone.at(), undone.reason()));
        return hold(row, () -> {
            if (exceptions.update(null, Wrappers.<FnbOrderException>lambdaUpdate()
                    .eq(FnbOrderException::getId, row.getId())
                    .eq(FnbOrderException::getVersion, row.getVersion())
                    .eq(FnbOrderException::getStatus, OrderExceptionContracts.HANDLED)
                    .set(FnbOrderException::getStatus, OrderExceptionContracts.OPEN)
                    .set(FnbOrderException::getResolution, null)
                    .set(FnbOrderException::getReturnNo, null)
                    .set(FnbOrderException::getHandledBy, null)
                    .set(FnbOrderException::getHandledAt, null)
                    .set(FnbOrderException::getHandledReason, null)
                    .set(FnbOrderException::getDetailJson, json.writeValueAsString(detail))
                    .set(FnbOrderException::getUpdatedBy, undone.actorNo())
                    .set(FnbOrderException::getVersion, row.getVersion() + 1)) != 1) return false;
            publish(row, "OPENED", detail);
            return true;
        });
    }

    /** 这次缺货已由人结束（例如在别处退过款），不再自动退。 */
    public boolean shortageClosed(ShortageFact fact) {
        var row = find(fact.entityNo(), fact.storeNo(), OrderExceptionContracts.SHORTAGE_UNREFUNDED, fact.eventNo());
        return row != null && OrderExceptionContracts.CLOSE.equals(row.getResolution());
    }

    /** 这批里等着退钱的缺货菜。 */
    public List<FnbOrderException> openShortages(String entity, String store, String batchNo) {
        return scoped(() -> exceptions.selectList(Wrappers.<FnbOrderException>lambdaQuery()
                .eq(FnbOrderException::getEntityNo, entity)
                .eq(FnbOrderException::getStoreNo, store)
                .eq(FnbOrderException::getBatchNo, batchNo)
                .eq(FnbOrderException::getKind, OrderExceptionContracts.SHORTAGE_UNREFUNDED)
                .eq(FnbOrderException::getStatus, OrderExceptionContracts.OPEN)));
    }

    /** 这张门店订单记过的直接退款，核对中、处理过的都在。批次与预点单给一个。 */
    public List<FnbOrderException> refunds(String entity, String store, String storeOrderNo, String batchNo,
            String checkNo) {
        return scoped(() -> exceptions.selectList(Wrappers.<FnbOrderException>lambdaQuery()
                        .eq(FnbOrderException::getEntityNo, entity)
                        .eq(FnbOrderException::getStoreNo, store)
                        .eq(FnbOrderException::getKind, OrderExceptionContracts.REFUNDED_ELSEWHERE)
                        .eq(batchNo != null, FnbOrderException::getBatchNo, batchNo)
                        .eq(batchNo == null, FnbOrderException::getCheckNo, checkNo)
                        .orderByAsc(FnbOrderException::getId))).stream()
                .filter(row -> storeOrderNo.equals(detail(row).storeOrderNo())).toList();
    }

    /** 最近 7 天记下、还等着处理的直接退款，新的在前。 */
    public List<FnbOrderException> openRefunds(int limit) {
        return scoped(() -> exceptions.selectList(Wrappers.<FnbOrderException>lambdaQuery()
                .eq(FnbOrderException::getKind, OrderExceptionContracts.REFUNDED_ELSEWHERE)
                .eq(FnbOrderException::getStatus, OrderExceptionContracts.OPEN)
                .ge(FnbOrderException::getCreatedAt, now().minusDays(7))
                .orderByDesc(FnbOrderException::getId).last("LIMIT " + limit)));
    }

    private FnbOrderException find(String entity, String store, String kind, String source) {
        return scoped(() -> exceptions.selectOne(Wrappers.<FnbOrderException>lambdaQuery()
                .eq(FnbOrderException::getEntityNo, entity)
                .eq(FnbOrderException::getStoreNo, store)
                .eq(FnbOrderException::getKind, kind)
                .eq(FnbOrderException::getSourceNo, source)));
    }

    private boolean hold(FnbOrderException row, BooleanSupplier work) {
        return Boolean.TRUE.equals(scoped(() -> row.getBatchNo() == null
                ? tx.execute(status -> work.getAsBoolean())
                : lock.hold(row.getEntityNo(), row.getStoreNo(), row.getBatchNo(), null,
                        locked -> work.getAsBoolean())));
    }

    private void publish(FnbOrderException row, String action) {
        publish(row, action, detail(row));
    }

    private void publish(FnbOrderException row, String action, Detail detail) {
        publisher.publish(new FoodOrderExceptionChanged(row.getEntityNo(), row.getStoreNo(), row.getExceptionNo(),
                        row.getKind(), row.getBatchNo(), row.getCheckNo(), row.getTableNo(), action,
                        detail.undone() == null ? 0 : detail.undone().size()),
                new PublishOptions("FOOD:EXCEPTION:" + row.getExceptionNo(), 1));
    }

    /** {@code updated_at} 和公共填充一样用本机时区；其余时间是 UTC。 */
    private LocalDateTime touchedAt() {
        return RowTimes.local(clock.instant());
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    private static <T> T scoped(Supplier<T> work) {
        return DataScopeContext.executeWithoutScope(work);
    }
}
