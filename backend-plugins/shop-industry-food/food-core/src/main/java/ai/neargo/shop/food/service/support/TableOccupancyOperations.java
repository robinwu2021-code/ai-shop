package ai.neargo.shop.food.service.support;

import ai.neargo.shop.common.BaseEntity;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.entity.FnbTable;
import ai.neargo.shop.food.entity.FnbTableOccupancy;
import ai.neargo.shop.food.entity.FnbTableOperation;
import ai.neargo.shop.food.entity.FoodBusinessOperationRow;
import ai.neargo.shop.food.mapper.FoodIndustryOperationsMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableAreaMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOccupancyMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOperationMapper;
import ai.neargo.shop.food.mapper.ReservationTableMapper;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import ai.neargo.shop.food.policy.TableOccupancyPolicy;
import ai.neargo.shop.food.policy.TableResourceLocks;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.stream.Stream;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * 桌台模块对预点单开放的全部写入口：占台、结束占台、换台、并台、重新分配座位、桌台操作记录
 * （TDD-餐饮点餐主链 §2 M1）。
 *
 * <p>为什么单独成类：预点单与桌台是两个模块（两个事务、将来两种失败），预点单服务直接拿着占台表、
 * 桌台表、操作记录表的 Mapper 时，哪一行属于哪一步只能靠读注释分辨。搬到这里之后，预点单服务
 * 只能经这些方法动桌台，{@code FoodModuleWriteBoundaryTest} 守着不回潮。
 *
 * <p>事务都在行业库上，由本类自己开；调用方不能已经在事务里。预点单一侧的校验（版本、可否改动）
 * 以回调传进来，在行业事务内、重放判断之后执行 —— 顺序与搬之前一致。它不是对外的 Service：
 * 入参用了本模块的实体，所以放在 support 而不是 food-api 的 service 契约里。
 */
public final class TableOccupancyOperations {
    /** 占台的归属方：一张预点单在桌台这边只需要这几项。 */
    public record Owner(String entityNo, String storeNo, String checkNo, int partySize) {
    }

    /** 一桌空出来之后要做的事（撤掉这桌还没入单的扫码会话）；在行业事务提交之后调用。 */
    @FunctionalInterface
    public interface Vacated {
        void accept(String entityNo, String storeNo, String tableNo, String actor);
    }

    private static final String IDLE = "IDLE";

    private final TableMapper tables;
    private final TableOccupancyMapper occupancies;
    private final TableOperationMapper operations;
    private final ReservationTableMapper reservationTables;
    private final FoodIndustryOperationsMapper industry;
    private final TableResourceLocks locks;
    private final TransactionTemplate industryTx;
    private final TransactionTemplate followUpTx;
    private final ObjectMapper json;
    private final Vacated vacated;
    /** 两个补做扫描各自的账单号游标：一页满了下一轮从页尾接着扫，不满就回到开头。各实例各扫各的，处理是幂等的。 */
    private final AtomicReference<String> closingCursor = new AtomicReference<>("");
    private final AtomicReference<String> openingCursor = new AtomicReference<>("");

    public TableOccupancyOperations(
            TableAreaMapper areas,
            TableMapper tables,
            TableOccupancyMapper occupancies,
            TableOperationMapper operations,
            ReservationTableMapper reservationTables,
            FoodIndustryOperationsMapper industry,
            PlatformTransactionManager industryManager,
            ObjectMapper json,
            Vacated vacated) {
        this.tables = tables;
        this.occupancies = occupancies;
        this.operations = operations;
        this.reservationTables = reservationTables;
        this.industry = industry;
        this.locks = new TableResourceLocks(areas, tables);
        this.industryTx = new TransactionTemplate(industryManager);
        this.followUpTx = new TransactionTemplate(industryManager);
        this.followUpTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.followUpTx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.industryTx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.json = json;
        this.vacated = vacated;
    }

    // ---------- 读 ----------

    /** 一张预点单在用的占台；同一桌出现两条是数据坏了，拒绝继续。 */
    public List<FnbTableOccupancy> active(String entity, String checkNo) {
        var active = occupancies.activeForCheck(entity, checkNo);
        if (active.stream().map(FnbTableOccupancy::getTableNo).distinct().count() != active.size()) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        return active;
    }

    /** 不做重复校验的原样读取：开台重放与补偿只关心「有没有」。 */
    public boolean occupied(String entity, String checkNo) {
        return !occupancies.activeForCheck(entity, checkNo).isEmpty();
    }

    /** 只读桌台行，不加锁。 */
    public List<FnbTable> tableRows(String entity, String store, List<String> numbers) {
        if (numbers.isEmpty()) {
            return List.of();
        }
        return tables.selectList(Wrappers.<FnbTable>lambdaQuery()
                .eq(FnbTable::getEntityNo, entity)
                .eq(FnbTable::getStoreNo, store)
                .in(FnbTable::getTableNo, numbers));
    }

    /** 待清的桌子还没准备好，不接新客人（扫码、先付下单）；开台、入座在分配座位时挡。 */
    public void requireReady(String entity, String store, String tableNo) {
        var rows = tableRows(entity, store, List.of(tableNo));
        if (rows.size() == 1 && FnbTable.TO_CLEAN.equals(rows.getFirst().getTurnoverState())) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    /** 这张预点单上外部占用或还没落地的桌台操作数；大于零时不许再动它的桌台。 */
    public long externalOrPending(String entity, String checkNo) {
        return operations.externalOrPendingForCheck(entity, checkNo);
    }

    public FnbTableOperation findOperation(String entity, String store, String operationNo) {
        var rows = operations.selectList(Wrappers.<FnbTableOperation>lambdaQuery()
                .eq(FnbTableOperation::getEntityNo, entity)
                .eq(FnbTableOperation::getStoreNo, store)
                .eq(FnbTableOperation::getOperationNo, operationNo)
                .last("LIMIT 1"));
        return rows.isEmpty() ? null : rows.getFirst();
    }

    /** 行业步已做、预点单那一步超过 cutoff 仍没落地的操作，最旧的在前。 */
    public List<FnbTableOperation> stalled(LocalDateTime cutoff, int limit) {
        return operations.selectList(Wrappers.<FnbTableOperation>lambdaQuery()
                .eq(FnbTableOperation::getStatus, "RECOVERING")
                .lt(FnbTableOperation::getUpdatedAt, cutoff)
                .orderByAsc(FnbTableOperation::getUpdatedAt)
                .last("LIMIT " + Math.max(1, limit)));
    }

    public static String mode(List<FnbTableOccupancy> active) {
        if (active.isEmpty()) {
            return "EXCLUSIVE";
        }
        String mode = active.getFirst().getSharingMode();
        if (mode == null || active.stream().anyMatch(row -> !mode.equals(row.getSharingMode()))) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        return mode;
    }

    public static List<String> tableNos(List<FnbTableOccupancy> active) {
        return active.stream().map(FnbTableOccupancy::getTableNo).distinct().sorted().toList();
    }

    /** 挂了外部资源的桌台或占台不归这里动。 */
    public static void localResources(List<FnbTableOccupancy> active, List<FnbTable> tables) {
        if (active.stream().anyMatch(row -> row.getResourceClaimNo() != null)
                || tables.stream().anyMatch(row -> row.getResourceNo() != null)) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
    }

    // ---------- 开台 ----------

    /**
     * 开台第一步：锁桌、分配座位、写占台、更新翻台。这张预点单号已经占过（同一请求重放）就不再占。
     * 独立拼桌另记一条操作记录；补偿后用同一请求重试时记录已在，不再写。
     */
    public void occupyForOpening(
            Owner owner,
            String actor,
            String sharingMode,
            List<String> targets,
            Map<String, Long> versions,
            Instant reservedUntil,
            String action,
            String operationNo,
            String key,
            String hash) {
        inIndustry(() -> {
            if (targets.isEmpty() || occupied(owner.entityNo(), owner.checkNo())) {
                return;
            }
            var locked = locks.lock(owner.entityNo(), owner.storeNo(), targets, versions, true);
            var allocation =
                    allocation(owner.entityNo(), locked, owner.partySize(), sharingMode, null, reservedUntil);
            occupy(owner, allocation, sharingMode, actor);
            touch(owner.entityNo(), locked, actor, IDLE);
            if (action.equals("SHARE_TABLE") && !recorded(owner.entityNo(), operationNo)) {
                record(owner, 0L, operationNo, action, key, hash, Map.of("tableVersions", versions), actor,
                        "独立拼桌", "APPLIED");
            }
        });
    }

    /**
     * 开台的补偿：预点单不存在时，结束这个预点单号上的占台并更新翻台（可重复执行）。
     * 先锁桌（同一预点单号的开台、补偿、扫描都要先拿这把锁），锁住之后再问预点单在不在。
     */
    public void releaseOpening(
            String entity, String store, String checkNo, String actor, BiPredicate<String, String> checkExists) {
        industryTx.executeWithoutResult(status -> {
            var active = occupancies.activeForCheck(entity, checkNo);
            if (active.isEmpty()) {
                return;
            }
            var locked = locks.lock(entity, store, tableNos(active), null, false);
            if (checkExists.test(entity, checkNo)) {
                return;
            }
            endOccupancies(occupancies.activeForCheck(entity, checkNo), "COMPENSATED");
            touch(entity, locked, actor, IDLE);
        });
    }

    /** 开台补偿的扫描：开台超过 olderThan 仍没有预点单的占台，结束它。返回结束的预点单号数。 */
    public int recoverOpenings(Duration olderThan, int limit, BiPredicate<String, String> checkExists) {
        var cutoff = LocalDateTime.ofInstant(Instant.now().minus(olderThan), ZoneOffset.UTC);
        // 不设开台时间下限（任务停过也要补上）；在用占台受桌台数限制，按预点单号游标逐页扫完一圈。
        int ended = 0;
        var page = industry.activeOccupanciesStartedBefore(cutoff, openingCursor.get(), limit);
        advance(openingCursor, page, limit);
        for (var row : page) {
            String entity = row.text("entity_no");
            String check = row.text("check_no");
            if (checkExists.test(entity, check)) {
                continue;
            }
            releaseOpening(entity, row.text("store_no"), check, "SYSTEM", checkExists);
            ended++;
        }
        return ended;
    }

    /**
     * 清台补做的扫描：预点单已作废、结帐或放台，占台却还在的，结束占台并更新翻台。
     * 「该不该放」由预点单一侧回答。返回处理的预点单数。
     */
    public int recoverClosings(int limit, BiPredicate<String, String> released) {
        int ended = 0;
        var page = industry.activeOccupancyChecks(closingCursor.get(), limit);
        advance(closingCursor, page, limit);
        for (var row : page) {
            String entity = row.text("entity_no");
            String store = row.text("store_no");
            String number = row.text("check_no");
            if (!released.test(entity, number)) {
                continue;
            }
            industryTx.executeWithoutResult(status -> {
                var still = active(entity, number);
                if (still.isEmpty()) {
                    return;
                }
                var locked = locks.lock(entity, store, tableNos(still), null, false);
                endOccupancies(still, "CLEARED");
                touch(entity, locked, "SYSTEM", FnbTable.TO_CLEAN);
            });
            ended++;
        }
        return ended;
    }

    // ---------- 改座位、清台、换台 ----------

    /**
     * 按人数重新分配这张预点单各桌的座位并更新翻台。guard 是预点单一侧的校验，在行业事务里先跑。
     * 补偿时 requireEnabled 为假：桌在两步之间被停用，座位照样要分回去。
     */
    public void reseat(
            String entity, String store, String checkNo, String actor, int partySize, boolean requireEnabled,
            Runnable guard) {
        inIndustry(() -> {
            guard.run();
            var active = active(entity, checkNo);
            var locked = locks.lock(entity, store, tableNos(active), null, requireEnabled);
            localResources(active, locked);
            var allocation = allocation(entity, locked, partySize, mode(active), checkNo, null);
            for (var row : active) {
                row.setSeats(allocation.get(row.getTableNo()));
                if (occupancies.updateById(row) != 1) {
                    throw BizException.of(ErrorCode.CONFLICT);
                }
            }
            touch(entity, locked, actor, IDLE);
        });
    }

    /** 桌台一步：在行业事务里执行；这个操作号的操作记录已在（重放）就跳过。 */
    public void step(String entity, String operationNo, Runnable work) {
        inIndustry(() -> {
            if (!recorded(entity, operationNo)) {
                work.run();
            }
        });
    }

    /**
     * 换台或并台，在 {@link #step} 里调用：先占新桌、再结束旧占台、更新翻台、写操作记录（RECOVERING，
     * 预点单那一步落地后才改成 APPLIED）。resultVersion 是预点单那一步加版本之后的值。
     */
    public void move(
            Owner owner,
            long resultVersion,
            List<String> targets,
            Map<String, Long> versions,
            String action,
            String operationNo,
            String key,
            String hash,
            Object expected,
            String actor,
            String reason) {
        String entity = owner.entityNo();
        var active = active(entity, owner.checkNo());
        var old = tableNos(active);
        var all = Stream.concat(old.stream(), targets.stream()).distinct().sorted().toList();
        boolean combine = action.equals("COMBINE_TABLES");
        if (combine && targets.stream().anyMatch(old::contains)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        if (!combine && !versions.keySet().equals(new HashSet<>(all))) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        var locked = locks.lock(entity, owner.storeNo(), all, combine ? null : versions, true);
        localResources(active, locked);
        if (combine) {
            for (var row : locked) {
                if (versions.containsKey(row.getTableNo())
                        && !row.getVersion().equals(versions.get(row.getTableNo()))) {
                    throw BizException.of(ErrorCode.CONFLICT);
                }
            }
        }
        var destination = combine ? all : targets;
        var targetRows = locked.stream().filter(table -> destination.contains(table.getTableNo())).toList();
        String mode = mode(active);
        var allocation = allocation(entity, targetRows, owner.partySize(), mode, owner.checkNo(), null);
        occupy(owner, allocation, mode, actor);
        endOccupancies(active, "MOVED");
        touch(entity, locked, actor, FnbTable.TO_CLEAN);
        record(owner, resultVersion, operationNo, action, key, hash, expected, actor, reason, "RECOVERING");
    }

    /**
     * 部分清台，在 {@link #step} 里调用：结束选中的占台，其余按人数重新分配座位，写操作记录（RECOVERING）。
     */
    public void clearPartially(
            Owner owner,
            long resultVersion,
            List<String> occupancyNos,
            String operationNo,
            String key,
            String hash,
            Object expected,
            String actor,
            String reason) {
        String entity = owner.entityNo();
        var live = active(entity, owner.checkNo());
        var locked = locks.lock(entity, owner.storeNo(), tableNos(live), null, false);
        localResources(live, locked);
        var remaining = live.stream().filter(row -> !occupancyNos.contains(row.getOccupancyNo())).toList();
        var remainingTables =
                locked.stream().filter(table -> tableNos(remaining).contains(table.getTableNo())).toList();
        var allocation =
                allocation(entity, remainingTables, owner.partySize(), mode(live), owner.checkNo(), null);
        for (var row : remaining) {
            row.setSeats(allocation.get(row.getTableNo()));
            if (row.getVersion() == Long.MAX_VALUE || occupancies.updateById(row) != 1) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
        }
        endOccupancies(live.stream().filter(row -> occupancyNos.contains(row.getOccupancyNo())).toList(), "CLEARED");
        touch(entity, locked, actor, FnbTable.TO_CLEAN);
        record(owner, resultVersion, operationNo, "CLEAR", key, hash, expected, actor, reason, "RECOVERING");
    }

    /** 全量清台，在 {@link #step} 里调用：预点单已不在营业，结束它全部占台、更新翻台、写操作记录。 */
    public void clearAll(
            Owner owner,
            long resultVersion,
            String operationNo,
            String key,
            String hash,
            Object expected,
            String actor,
            String reason) {
        var still = active(owner.entityNo(), owner.checkNo());
        var locked = locks.lock(owner.entityNo(), owner.storeNo(), tableNos(still), null, false);
        endOccupancies(still, "CLEARED");
        touch(owner.entityNo(), locked, actor, FnbTable.TO_CLEAN);
        record(owner, resultVersion, operationNo, "CLEAR", key, hash, expected, actor, reason, "APPLIED");
    }

    /**
     * 放台（人走、帐没结）：结束这张预点单还在用的占台、更新翻台。预点单一侧已经提交了放台才调；
     * 可重复执行，没有占台时什么都不做。
     */
    public void release(String entity, String store, String checkNo, String actor) {
        inIndustry(() -> {
            var still = active(entity, checkNo);
            if (still.isEmpty()) {
                return;
            }
            var locked = locks.lock(entity, store, tableNos(still), null, false);
            endOccupancies(active(entity, checkNo), "RELEASED");
            touch(entity, locked, actor, FnbTable.TO_CLEAN);
        });
    }

    // ---------- 先付桌 ----------

    /** 先付桌的一段占用在哪张桌：补做扫描按 id 翻页。 */
    public record PrepayTable(long id, String entityNo, String storeNo, String tableNo) {
    }

    /** 这张桌有没有进行中的先付占用；只读，不加锁。 */
    public boolean prepayOccupied(String entity, String tableNo) {
        return occupancies.selectCount(openPrepay().eq(FnbTableOccupancy::getEntityNo, entity)
                .eq(FnbTableOccupancy::getTableNo, tableNo)) > 0;
    }

    /** 门店里有进行中先付占用的桌。 */
    public List<String> prepayTables(String entity, String store) {
        var numbers = occupancies.selectList(openPrepay().eq(FnbTableOccupancy::getEntityNo, entity)).stream()
                .map(FnbTableOccupancy::getTableNo).distinct().toList();
        return tableRows(entity, store, numbers).stream().map(FnbTable::getTableNo).toList();
    }

    /** 进行中的先付占用，按 id 翻页（{@code after} 之后）。 */
    public List<PrepayTable> prepayAfter(long after, int limit) {
        return occupancies.selectList(openPrepay().gt(FnbTableOccupancy::getId, after)
                        .orderByAsc(FnbTableOccupancy::getId).last("LIMIT " + Math.max(1, limit)))
                .stream().map(row -> {
                    var table = tables.selectOne(Wrappers.<FnbTable>lambdaQuery()
                            .eq(FnbTable::getEntityNo, row.getEntityNo())
                            .eq(FnbTable::getTableNo, row.getTableNo()));
                    return new PrepayTable(row.getId(), row.getEntityNo(),
                            table == null ? null : table.getStoreNo(), row.getTableNo());
                }).toList();
    }

    private static LambdaQueryWrapper<FnbTableOccupancy> openPrepay() {
        return Wrappers.<FnbTableOccupancy>lambdaQuery()
                .eq(FnbTableOccupancy::getSourceKind, FnbTableOccupancy.PREPAY)
                .isNull(FnbTableOccupancy::getEndedAt);
    }

    /**
     * 先付单占桌：桌上没有进行中的占用才写一行，占座数按桌台座位数。锁住桌之后再问一次 {@code stillDining}，
     * 免得跟同时发生的撤单、到时错开。
     */
    public void openPrepay(String entity, String store, String tableNo, String batchNo, LocalDateTime startedAt,
            BooleanSupplier stillDining) {
        inIndustry(() -> {
            var locked = locks.lock(entity, store, List.of(tableNo), null, false);
            if (!occupancies.activeForTable(entity, tableNo).isEmpty() || !stillDining.getAsBoolean()) {
                return;
            }
            var row = new FnbTableOccupancy();
            row.setEntityNo(entity);
            row.setSourceKind(FnbTableOccupancy.PREPAY);
            row.setSourceNo(batchNo);
            row.setOccupancyNo(BizKey.next("FOCC"));
            row.setTableNo(tableNo);
            row.setSeats(Math.max(1, locked.getFirst().getCapacity()));
            row.setStartedAt(startedAt == null ? now() : startedAt);
            row.setSharingMode("EXCLUSIVE");
            initialize(row);
            occupancies.insert(row);
            touch(entity, locked, "SYSTEM", IDLE);
        });
    }

    /**
     * 结束先付占用。{@code verdict} 在锁住桌之后回答：还在用餐为空，否则是结束原因——EXPIRED 客人用过桌，
     * 转待清、撤扫码会话；COMPENSATED 没付成，桌直接空闲、会话留着可以重新下单。返回写下的结束原因。
     */
    public String endPrepay(String entity, String store, String tableNo,
            Function<FnbTableOccupancy, String> verdict) {
        var ended = new AtomicReference<String>();
        inIndustry(() -> {
            var locked = locks.lock(entity, store, List.of(tableNo), null, false);
            var open = occupancies.activeForTable(entity, tableNo).stream()
                    .filter(row -> FnbTableOccupancy.PREPAY.equals(row.getSourceKind())).toList();
            String reason = open.isEmpty() ? null : verdict.apply(open.getFirst());
            if (reason == null) {
                return;
            }
            boolean left = "EXPIRED".equals(reason);
            endOccupancies(open, reason);
            touch(entity, locked, "SYSTEM", left ? FnbTable.TO_CLEAN : IDLE, left);
            ended.set(reason);
        });
        return ended.get();
    }

    /**
     * 先付客人提早离开、店员确认清台：在调用方的行业事务里、锁住桌之后调，结束先付占用，提交后撤扫码会话并通知。
     * 没有占用，或有预点单占着，回冲突（预点单走结帐、放台）。桌台行由调用方改。
     */
    public void endPrepayEarly(FnbTable locked, String actor) {
        var open = occupancies.activeForTable(locked.getEntityNo(), locked.getTableNo());
        if (open.isEmpty() || open.stream().anyMatch(row -> !FnbTableOccupancy.PREPAY.equals(row.getSourceKind()))) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        endOccupancies(open, "CLEARED");
        afterCommit(() -> vacated.accept(locked.getEntityNo(), locked.getStoreNo(), locked.getTableNo(), actor));
    }

    /** 这些桌在 {@code since} 之后结束、而且客人确实走了的占用：清台、放台、用餐到时。换桌与没付成不算。 */
    public List<FnbTableOccupancy> departures(String entity, Collection<String> tableNos, LocalDateTime since) {
        return occupancies.selectList(Wrappers.<FnbTableOccupancy>lambdaQuery()
                .eq(FnbTableOccupancy::getEntityNo, entity)
                .in(FnbTableOccupancy::getTableNo, tableNos)
                .gt(FnbTableOccupancy::getEndedAt, since)
                .in(FnbTableOccupancy::getEndReason, "CLEARED", "RELEASED", "EXPIRED"));
    }

    /** 预点单那一步有了结果：把还在 RECOVERING 的操作记录改成 APPLIED 或 FAILED。 */
    public void mark(String entity, String operationNo, String status) {
        industryTx.executeWithoutResult(s -> operations.update(null, Wrappers.<FnbTableOperation>lambdaUpdate()
                .eq(FnbTableOperation::getEntityNo, entity)
                .eq(FnbTableOperation::getOperationNo, operationNo)
                .eq(FnbTableOperation::getStatus, "RECOVERING")
                .set(FnbTableOperation::getStatus, status)
                .set(FnbTableOperation::getUpdatedAt, LocalDateTime.now())));
    }

    // ---------- 内部 ----------

    private void inIndustry(Runnable work) {
        try {
            industryTx.executeWithoutResult(status -> work.run());
        } catch (ConcurrencyFailureException | DuplicateKeyException conflict) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    private boolean recorded(String entity, String operationNo) {
        return operations.selectCount(Wrappers.<FnbTableOperation>lambdaQuery()
                .eq(FnbTableOperation::getEntityNo, entity)
                .eq(FnbTableOperation::getOperationNo, operationNo)) > 0;
    }

    private Map<String, Integer> allocation(
            String entity, List<FnbTable> targets, int party, String mode, String own, Instant reservedUntil) {
        var at = Instant.now();
        if (reservedUntil != null && !reservedUntil.isAfter(at)) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        if (reservationTables != null) {
            for (var table : targets) {
                long conflicts = reservedUntil == null
                        ? reservationTables.pending(entity, table.getStoreNo(), table.getTableNo(), local(at))
                        : reservationTables.overlaps(entity, table.getStoreNo(), table.getTableNo(), local(at),
                                local(reservedUntil), null);
                if (conflicts > 0) {
                    throw BizException.of(ErrorCode.CONFLICT);
                }
            }
        }
        var active = new LinkedHashMap<String, List<FnbTableOccupancy>>();
        for (var table : targets) {
            active.put(table.getTableNo(), occupancies.activeForTable(entity, table.getTableNo()));
        }
        return TableOccupancyPolicy.allocate(targets, active, party, mode, own);
    }

    private void occupy(Owner owner, Map<String, Integer> allocation, String mode, String actor) {
        for (var target : allocation.entrySet()) {
            var row = new FnbTableOccupancy();
            row.setEntityNo(owner.entityNo());
            row.setCheckNo(owner.checkNo());
            row.setSourceKind(FnbTableOccupancy.CHECK);
            row.setSourceNo(owner.checkNo());
            row.setOccupancyNo(BizKey.next("FOCC"));
            row.setTableNo(target.getKey());
            row.setSeats(target.getValue());
            row.setStartedAt(now());
            row.setSharingMode(mode);
            initialize(row);
            occupancies.insert(row);
        }
    }

    private void endOccupancies(List<FnbTableOccupancy> active, String reason) {
        for (var row : active) {
            row.setEndReason(reason);
            row.setEndedAt(now());
            if (row.getVersion() == Long.MAX_VALUE || occupancies.updateById(row) != 1) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
        }
    }

    /** 按占台更新翻台。空出来的桌落 vacant：客人用过的待清，开台没成功的直接空闲；已经待清的留着等店员确认。 */
    private void touch(String entity, List<FnbTable> locked, String actor, String vacant) {
        touch(entity, locked, actor, vacant, true);
    }

    private void touch(String entity, List<FnbTable> locked, String actor, String vacant, boolean guestsLeft) {
        for (var table : locked) {
            boolean empty = occupancies.activeForTable(entity, table.getTableNo()).isEmpty();
            if (!empty) {
                table.setTurnoverState("IN_USE");
            } else if (!FnbTable.TO_CLEAN.equals(table.getTurnoverState())) {
                table.setTurnoverState(vacant);
            }
            if (table.getVersion() == Long.MAX_VALUE || tables.updateById(table) != 1) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
            // 扫码会话不在行业库：行业事务提交后再通知，行业事务回滚时桌并没有空出。
            if (empty && guestsLeft) {
                afterCommit(() -> vacated.accept(entity, table.getStoreNo(), table.getTableNo(), actor));
            }
        }
    }

    private void record(
            Owner owner,
            long resultVersion,
            String operationNo,
            String kind,
            String key,
            String hash,
            Object expected,
            String actor,
            String reason,
            String status) {
        var row = new FnbTableOperation();
        row.setEntityNo(owner.entityNo());
        row.setStoreNo(owner.storeNo());
        row.setOperationNo(operationNo);
        row.setKind(kind);
        row.setCheckNo(owner.checkNo());
        row.setRequestKey(FoodCommandFingerprint.hash(owner.entityNo(), kind, actor, key));
        row.setRequestHash(hash);
        row.setExpectedVersions(json.writeValueAsString(expected));
        row.setTargetScope(json.writeValueAsString(Map.of(
                "tableNos", tableNos(active(owner.entityNo(), owner.checkNo())),
                "partySize", owner.partySize(),
                "resultVersion", resultVersion)));
        row.setStatus(status);
        row.setReason(reason);
        initialize(row);
        operations.insert(row);
    }

    private static void advance(AtomicReference<String> cursor, List<FoodBusinessOperationRow> page, int limit) {
        cursor.set(page.size() < limit ? "" : page.getLast().text("check_no"));
    }

    /** 提交后的动作要另开事务：这时旧事务还挂在线程上，直接写会接到已经提交的那个上面，发事件也会被拒。 */
    private void afterCommit(Runnable work) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            work.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                followUpTx.executeWithoutResult(status -> work.run());
            }
        });
    }

    private static void initialize(BaseEntity row) {
        row.setVersion(0L);
        row.setDeleted(0);
    }

    private static LocalDateTime now() {
        return local(Instant.now().truncatedTo(ChronoUnit.MILLIS));
    }

    private static LocalDateTime local(Instant at) {
        return LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }
}
