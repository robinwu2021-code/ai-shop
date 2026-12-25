package ai.neargo.shop.food.service.support;

import java.util.stream.Collectors;
import java.util.ArrayList;
import ai.neargo.shop.food.dto.TableOccupancyVO;
import ai.neargo.shop.common.BaseEntity;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.TableCommands;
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
import java.util.function.BinaryOperator;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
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
    /** 先付换桌：操作记录的 check_no、target_check_no 记原桌、新桌两段占用的编号 */
    static final String PREPAY_TRANSFER = "PREPAY_TRANSFER";

    private final TableMapper tables;
    private final TableOccupancyMapper occupancies;
    private final TableOperationMapper operations;
    private final UpcomingReservations reservations;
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
        this.reservations = reservationTables == null ? null : new UpcomingReservations(reservationTables, json);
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

    /** 这几张预点单占过的桌，在用的和结束了的都有。 */
    public List<FnbTableOccupancy> histories(String entity, Collection<String> checkNos) {
        return occupancies.selectList(Wrappers.<FnbTableOccupancy>lambdaQuery()
                .eq(FnbTableOccupancy::getEntityNo, entity)
                .in(FnbTableOccupancy::getCheckNo, checkNos)
                .orderByAsc(FnbTableOccupancy::getOccupancyNo));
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

    /**
     * 先付下单前：待清的桌子不接新客人；桌上还没人坐的，后面的预约也不能太近。已经坐着的客人加点不受预约影响。
     * 开台、入座在分配座位时挡。
     */
    public void requireReady(String entity, String store, String tableNo) {
        var rows = tableRows(entity, store, List.of(tableNo));
        if (rows.size() != 1) {
            return;
        }
        if (FnbTable.TO_CLEAN.equals(rows.getFirst().getTurnoverState())) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        if (reservations != null && occupancies.activeForTable(entity, tableNo).isEmpty()) {
            reservations.requireFree(entity, rows.getFirst(), Instant.now(), null);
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
                .ne(FnbTableOperation::getKind, PREPAY_TRANSFER)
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
     * 「该不该放」由预点单一侧回答：给出占台的结束原因，空 = 不放。返回处理的预点单数。
     */
    public int recoverClosings(int limit, BinaryOperator<String> endReason) {
        int ended = 0;
        var page = industry.activeOccupancyChecks(closingCursor.get(), limit);
        advance(closingCursor, page, limit);
        for (var row : page) {
            String entity = row.text("entity_no");
            String store = row.text("store_no");
            String number = row.text("check_no");
            String reason = endReason.apply(entity, number);
            if (reason == null) {
                continue;
            }
            endClosed(entity, store, number, reason);
            ended++;
        }
        return ended;
    }

    /** 帐单已经结束的，结束它的占台、桌子转待清。锁住桌之后再读一次：店员可能刚清完，不能把清好的桌又标成待清。 */
    public void endClosed(String entity, String store, String checkNo) {
        endClosed(entity, store, checkNo, "CLEARED");
    }

    private void endClosed(String entity, String store, String checkNo, String reason) {
        industryTx.executeWithoutResult(status -> {
            var seated = active(entity, checkNo);
            if (seated.isEmpty()) {
                return;
            }
            var locked = locks.lock(entity, store, tableNos(seated), null, false);
            var still = active(entity, checkNo);
            endOccupancies(still, reason);
            var left = new HashSet<>(tableNos(still));
            touch(entity, locked.stream().filter(table -> left.contains(table.getTableNo())).toList(), "SYSTEM",
                    FnbTable.TO_CLEAN);
        });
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
        leave(entity, store, checkNo, actor, "RELEASED");
    }

    /** 帐单并到另一桌：客人是换过去的，不是先走。其余同 {@link #release}。 */
    public void mergedAway(String entity, String store, String checkNo, String actor) {
        leave(entity, store, checkNo, actor, "MOVED");
    }

    private void leave(String entity, String store, String checkNo, String actor, String reason) {
        inIndustry(() -> {
            var still = active(entity, checkNo);
            if (still.isEmpty()) {
                return;
            }
            var locked = locks.lock(entity, store, tableNos(still), null, false);
            endOccupancies(active(entity, checkNo), reason);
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
            if (prepayMoving(entity, tableNo) || !occupancies.activeForTable(entity, tableNo).isEmpty()
                    || !stillDining.getAsBoolean()) {
                return;
            }
            occupancies.insert(prepayRow(entity, tableNo, batchNo, Math.max(1, locked.getFirst().getCapacity()),
                    startedAt == null ? now() : startedAt));
            touch(entity, locked, "SYSTEM", IDLE);
        });
    }

    /** 只坐着一张帐单、那张帐单也只占这一桌时，是哪一段；拼桌、多桌的不算。 */
    public FnbTableOccupancy soleSeat(String entity, String tableNo) {
        var seated = occupancies.activeForTable(entity, tableNo);
        return seated.size() == 1 && FnbTableOccupancy.CHECK.equals(seated.getFirst().getSourceKind())
                && active(entity, seated.getFirst().getCheckNo()).size() == 1 ? seated.getFirst() : null;
    }

    /** 帐单坐着的那段占用改由先付单接着占：还是同一桌客人，坐下的时间、座位都照旧。 */
    public void seatToPrepay(String entity, String store, FnbTableOccupancy seat, String batchNo) {
        inIndustry(() -> {
            locks.lock(entity, store, List.of(seat.getTableNo()), null, false);
            occupancies.update(null, Wrappers.<FnbTableOccupancy>lambdaUpdate()
                    .eq(FnbTableOccupancy::getEntityNo, entity)
                    .eq(FnbTableOccupancy::getOccupancyNo, seat.getOccupancyNo())
                    .eq(FnbTableOccupancy::getCheckNo, seat.getCheckNo())
                    .isNull(FnbTableOccupancy::getEndedAt)
                    .set(FnbTableOccupancy::getSourceKind, FnbTableOccupancy.PREPAY)
                    .set(FnbTableOccupancy::getSourceNo, batchNo)
                    .set(FnbTableOccupancy::getCheckNo, null)
                    .set(FnbTableOccupancy::getSharingMode, "EXCLUSIVE")
                    .setSql("version=version+1"));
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
            // 换桌还没做完时批次还挂在原桌，不能把新桌当成没人
            String reason = open.isEmpty() || prepayMoving(entity, tableNo) ? null : verdict.apply(open.getFirst());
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
     * 付过钱的客人离开了、店员确认清台：在调用方的行业事务里、锁住桌之后调，结束这张桌的占用，提交后撤扫码会话并通知。
     * 先付的占用、付清的预点单（{@code paid}）能清；没有占用，或有没付清的预点单占着，回冲突（走结帐、放台）。
     * 桌台行由调用方改。
     */
    public void endPaid(FnbTable locked, String actor, Predicate<String> paid) {
        requireSettled(locked);
        var open = occupancies.activeForTable(locked.getEntityNo(), locked.getTableNo());
        if (open.isEmpty() || open.stream().anyMatch(row -> !FnbTableOccupancy.PREPAY.equals(row.getSourceKind())
                && (row.getCheckNo() == null || !paid.test(row.getCheckNo())))) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        endOccupancies(open, "CLEARED");
        afterCommit(() -> vacated.accept(locked.getEntityNo(), locked.getStoreNo(), locked.getTableNo(), actor));
    }

    /** 清台前调：正在换桌的两张桌都不能清。 */
    public void requireSettled(FnbTable locked) {
        if (prepayMoving(locked.getEntityNo(), locked.getTableNo())) {
            throw BizException.of(ErrorCode.FOOD_TABLE_MOVING);
        }
    }

    /** 这些桌在 {@code since} 之后结束、而且客人确实走了的占用：清台、放台、用餐到时。换桌与没付成不算。 */
    public List<FnbTableOccupancy> departures(String entity, Collection<String> tableNos, LocalDateTime since) {
        return occupancies.selectList(Wrappers.<FnbTableOccupancy>lambdaQuery()
                .eq(FnbTableOccupancy::getEntityNo, entity)
                .in(FnbTableOccupancy::getTableNo, tableNos)
                .gt(FnbTableOccupancy::getEndedAt, since)
                .in(FnbTableOccupancy::getEndReason, "CLEARED", "RELEASED", "EXPIRED"));
    }

    // ---------- 先付换桌（TDD-餐饮先付换桌与完成 §2） ----------

    /** 一次先付换桌；{@code batchNos} 是要跟着换的批次，动批次之前先记下。 */
    public record PrepayTransfer(String operationNo, String status, String requestHash, String entityNo,
            String storeNo, String fromTableNo, String toTableNo, LocalDateTime movedAt, String operatorNo,
            List<String> batchNos, String fromOccupancyNo, String toOccupancyNo) {
    }

    /**
     * 换桌的桌台一步：结束原桌占用、原桌转待清，新桌接着占（开始时间、座位数、开台人照旧），写操作记录（RECOVERING）。
     * {@code admit} 在锁住两张桌之后跑，查有没有正在付款、正在点餐。
     */
    public void transferPrepay(String entity, String store, TableCommands.PrepayTransfer req, String operationNo,
            String key, String hash, String actor, Runnable admit) {
        String from = req.fromTableNo();
        String to = req.toTableNo();
        inIndustry(() -> {
            if (recorded(entity, operationNo)) {
                return;
            }
            var versions = Map.of(from, req.fromVersion(), to, req.toVersion());
            var locked = locks.lock(entity, store, List.of(from, to), versions, false);
            if (prepayMoving(entity, from) || prepayMoving(entity, to)) {
                throw BizException.of(ErrorCode.FOOD_TABLE_MOVING);
            }
            var open = occupancies.activeForTable(entity, from);
            if (open.size() != 1 || !FnbTableOccupancy.PREPAY.equals(open.getFirst().getSourceKind())) {
                throw BizException.of(ErrorCode.FOOD_TABLE_NOT_PREPAID);
            }
            var target = locked.stream().filter(row -> row.getTableNo().equals(to)).findFirst().orElseThrow();
            if (!"ACTIVE".equals(target.getStatus()) || !IDLE.equals(target.getTurnoverState())
                    || target.getResourceNo() != null || !occupancies.activeForTable(entity, to).isEmpty()) {
                throw BizException.of(ErrorCode.FOOD_TABLE_TARGET_BUSY);
            }
            if (reservations != null) {
                reservations.requireFree(entity, target, Instant.now(), null);
            }
            admit.run();
            var old = open.getFirst();
            endOccupancies(open, "MOVED");
            var row = prepayRow(entity, to, old.getSourceNo(), old.getSeats(), old.getStartedAt());
            row.setCreatedBy(old.getCreatedBy());
            occupancies.insert(row);
            // 会话要跟着换，不能当成客人走了撤掉
            touch(entity, locked, actor, FnbTable.TO_CLEAN, false);
            var operation = new FnbTableOperation();
            operation.setEntityNo(entity);
            operation.setStoreNo(store);
            operation.setOperationNo(operationNo);
            operation.setKind(PREPAY_TRANSFER);
            operation.setCheckNo(old.getOccupancyNo());
            operation.setTargetCheckNo(row.getOccupancyNo());
            operation.setRequestKey(FoodCommandFingerprint.hash(entity, PREPAY_TRANSFER, actor, key));
            operation.setRequestHash(hash);
            operation.setExpectedVersions(json.writeValueAsString(versions));
            operation.setTargetScope(json.writeValueAsString(
                    new TransferScope(from, to, old.getEndedAt(), actor, List.of(), 0)));
            operation.setStatus("RECOVERING");
            operation.setReason(req.reason());
            initialize(operation);
            operations.insert(operation);
        });
    }

    private record TransferScope(String fromTableNo, String toTableNo, LocalDateTime movedAt, String operatorNo,
            List<String> batchNos, long resultVersion) {
    }

    public PrepayTransfer findPrepayTransfer(String entity, String store, String operationNo) {
        var row = findOperation(entity, store, operationNo);
        return row == null ? null : transfer(row);
    }

    /** 桌已换、其余几步超过 cutoff 还没做完的换桌，最旧的在前。 */
    public List<PrepayTransfer> stalledPrepayTransfers(LocalDateTime cutoff, int limit) {
        return transfers(w -> w.eq(FnbTableOperation::getStatus, "RECOVERING")
                .lt(FnbTableOperation::getUpdatedAt, cutoff)
                .orderByAsc(FnbTableOperation::getUpdatedAt).last("LIMIT " + Math.max(1, limit)));
    }

    /** 这张桌正在换桌、还没做完：这时不能清台、不能再换，也不按批次改占用。 */
    public boolean prepayMoving(String entity, String tableNo) {
        return transfers(w -> w.eq(FnbTableOperation::getEntityNo, entity)
                .eq(FnbTableOperation::getStatus, "RECOVERING")).stream()
                .anyMatch(t -> tableNo.equals(t.fromTableNo()) || tableNo.equals(t.toTableNo()));
    }

    /** 这张桌上一段占用是换走的、还没清台：漏在这张桌的单要跟到新桌。不是这样就为空。 */
    public PrepayTransfer lastTransferFrom(String entity, String store, String tableNo) {
        var table = tableRows(entity, store, List.of(tableNo));
        if (table.size() != 1 || !FnbTable.TO_CLEAN.equals(table.getFirst().getTurnoverState())) {
            return null;
        }
        var last = occupancies.selectList(Wrappers.<FnbTableOccupancy>lambdaQuery()
                .eq(FnbTableOccupancy::getEntityNo, entity).eq(FnbTableOccupancy::getTableNo, tableNo)
                .orderByDesc(FnbTableOccupancy::getId).last("LIMIT 1"));
        return last.isEmpty() || !"MOVED".equals(last.getFirst().getEndReason()) ? null
                : transfersOf(entity, List.of(last.getFirst().getOccupancyNo())).stream()
                        .filter(t -> t.fromOccupancyNo().equals(last.getFirst().getOccupancyNo()))
                        .findFirst().orElse(null);
    }

    /** 这几段占用各自换来、换走的那几次。 */
    public List<PrepayTransfer> transfersOf(String entity, List<String> occupancyNos) {
        return occupancyNos.isEmpty() ? List.of() : transfers(w -> w.eq(FnbTableOperation::getEntityNo, entity)
                .and(x -> x.in(FnbTableOperation::getCheckNo, occupancyNos)
                        .or().in(FnbTableOperation::getTargetCheckNo, occupancyNos)));
    }

    /** 预点单换桌、拼桌一次：之前那几段占用、之后那几段占用。 */
    public record CheckMove(FnbTableOperation operation, List<FnbTableOccupancy> before,
            List<FnbTableOccupancy> after) {
    }

    /**
     * 这些预点单换过、拼过的桌。每次操作都把占用整批换新，之后那一批的张数记在操作记录里，
     * 所以从最后一次往回数就知道哪几段是哪一次的，不用按时间猜。
     */
    public List<CheckMove> checkMoves(String entity, Collection<String> checkNos) {
        if (checkNos.isEmpty()) {
            return List.of();
        }
        var moves = operations.selectList(Wrappers.<FnbTableOperation>lambdaQuery()
                        .eq(FnbTableOperation::getEntityNo, entity)
                        .in(FnbTableOperation::getCheckNo, checkNos)
                        .in(FnbTableOperation::getKind, TableOccupancyVO.TRANSFER, TableOccupancyVO.COMBINE_TABLES)
                        .orderByDesc(FnbTableOperation::getId))
                .stream().collect(Collectors.groupingBy(FnbTableOperation::getCheckNo));
        if (moves.isEmpty()) {
            return List.of();
        }
        var stays = occupancies.selectList(Wrappers.<FnbTableOccupancy>lambdaQuery()
                        .eq(FnbTableOccupancy::getEntityNo, entity)
                        .in(FnbTableOccupancy::getCheckNo, moves.keySet())
                        .orderByAsc(FnbTableOccupancy::getId))
                .stream().collect(Collectors.groupingBy(FnbTableOccupancy::getCheckNo));
        var result = new ArrayList<CheckMove>();
        moves.forEach((check, rows) -> {
            var left = stays.getOrDefault(check, List.of());
            var sizes = rows.stream().map(row -> json.readTree(row.getTargetScope()).path("tableNos").size()).toList();
            for (int i = 0; i < rows.size(); i++) {
                int start = left.size() - sizes.get(i);
                // 旧记录对不上时宁可不给
                if (sizes.get(i) == 0 || start < 1) {
                    return;
                }
                var after = left.subList(start, left.size());
                left = left.subList(0, start);
                int previous = i + 1 < rows.size() ? Math.max(0, start - sizes.get(i + 1)) : 0;
                result.add(new CheckMove(rows.get(i), List.copyOf(left.subList(previous, start)), List.copyOf(after)));
            }
        });
        return result;
    }

    /** {@code since}（UTC）之后换过桌的批次；同一批换过几次就有几条。 */
    public List<PrepayTransfer> transfersSince(String entity, LocalDateTime since) {
        return transfers(w -> w.eq(FnbTableOperation::getEntityNo, entity)
                .ge(FnbTableOperation::getCreatedAt, RowTimes.local(since.toInstant(ZoneOffset.UTC))));
    }

    /** 批次改桌之前先记下是哪几批：判断客人走没走时要知道它们什么时候到新桌的。 */
    public void recordTransferred(PrepayTransfer transfer, List<String> batchNos) {
        inIndustry(() -> {
            var row = findOperation(transfer.entityNo(), transfer.storeNo(), transfer.operationNo());
            var seen = scope(row);
            var all = Stream.concat(seen.batchNos().stream(), batchNos.stream()).distinct().toList();
            row.setTargetScope(json.writeValueAsString(new TransferScope(seen.fromTableNo(), seen.toTableNo(),
                    seen.movedAt(), seen.operatorNo(), all, 0)));
            if (operations.updateById(row) != 1) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
        });
    }

    /** 最后一步：锁住两张桌，再问一次原桌还有没有漏下的单；没有才记为做完。返回做完了没有。 */
    public boolean landPrepayTransfer(PrepayTransfer transfer, BooleanSupplier nothingLeft) {
        var landed = new AtomicReference<>(false);
        inIndustry(() -> {
            locks.lock(transfer.entityNo(), transfer.storeNo(),
                    List.of(transfer.fromTableNo(), transfer.toTableNo()), null, false);
            if (nothingLeft.getAsBoolean()) {
                mark(transfer.entityNo(), transfer.operationNo(), "APPLIED");
                landed.set(true);
            }
        });
        return landed.get();
    }

    private List<PrepayTransfer> transfers(Consumer<LambdaQueryWrapper<FnbTableOperation>> filter) {
        var query = Wrappers.<FnbTableOperation>lambdaQuery().eq(FnbTableOperation::getKind, PREPAY_TRANSFER);
        filter.accept(query);
        return operations.selectList(query).stream().map(this::transfer).toList();
    }

    private PrepayTransfer transfer(FnbTableOperation row) {
        var scope = scope(row);
        return new PrepayTransfer(row.getOperationNo(), row.getStatus(), row.getRequestHash(), row.getEntityNo(),
                row.getStoreNo(), scope.fromTableNo(), scope.toTableNo(), scope.movedAt(), scope.operatorNo(),
                scope.batchNos(), row.getCheckNo(), row.getTargetCheckNo());
    }

    private TransferScope scope(FnbTableOperation row) {
        var tree = json.readTree(row.getTargetScope());
        // 有的库把 JSON 列读回成带引号的字符串，再解一层
        return json.treeToValue(tree.isString() ? json.readTree(tree.asString()) : tree, TransferScope.class);
    }

    private static FnbTableOccupancy prepayRow(String entity, String tableNo, String sourceNo, int seats,
            LocalDateTime startedAt) {
        var row = new FnbTableOccupancy();
        row.setEntityNo(entity);
        row.setSourceKind(FnbTableOccupancy.PREPAY);
        row.setSourceNo(sourceNo);
        row.setOccupancyNo(BizKey.next("FOCC"));
        row.setTableNo(tableNo);
        row.setSeats(seats);
        row.setStartedAt(startedAt);
        row.setSharingMode("EXCLUSIVE");
        initialize(row);
        return row;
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
        var active = new LinkedHashMap<String, List<FnbTableOccupancy>>();
        for (var table : targets) {
            var seated = occupancies.activeForTable(entity, table.getTableNo());
            active.put(table.getTableNo(), seated);
            // 自己已经坐着的桌不再问预约：改人数、部分清台、加桌都不是新占一张桌
            if (reservations != null
                    && seated.stream().noneMatch(row -> own != null && own.equals(row.getCheckNo()))) {
                reservations.requireFree(entity, table, at, reservedUntil);
            }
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
        row.setCreatedBy(actor);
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
