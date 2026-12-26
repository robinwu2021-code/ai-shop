package ai.neargo.shop.food.service.support;

import static ai.neargo.shop.food.dto.TableRecordVO.CUSTOMER;
import static ai.neargo.shop.food.dto.TableRecordVO.STAFF;
import static ai.neargo.shop.food.dto.TableRecordVO.SYSTEM;

import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.food.service.impl.CheckGiftServiceImpl;
import ai.neargo.shop.food.service.impl.CheckRegroupServiceImpl;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.dto.TableCommands;
import ai.neargo.shop.food.dto.TableRecordVO;
import ai.neargo.shop.food.dto.TableRecordVO.Item;
import ai.neargo.shop.food.entity.FnbCheck;
import ai.neargo.shop.food.entity.FnbCheckCart;
import ai.neargo.shop.food.entity.FnbCoreOrderBinding;
import ai.neargo.shop.food.entity.FnbGuestSession;
import ai.neargo.shop.food.entity.FnbKitchenEvent;
import ai.neargo.shop.food.entity.FnbKitchenTask;
import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbOrderLine;
import ai.neargo.shop.food.entity.FnbReturn;
import ai.neargo.shop.food.entity.FnbReturnAction;
import ai.neargo.shop.food.entity.FnbReturnAmendment;
import ai.neargo.shop.food.entity.FnbReturnItem;
import ai.neargo.shop.food.entity.FnbSettlement;
import ai.neargo.shop.food.entity.FnbTable;
import ai.neargo.shop.food.entity.FnbTableOccupancy;
import ai.neargo.shop.food.entity.FnbTableOperation;
import ai.neargo.shop.food.mapper.FoodMappers.CheckCartMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper.Attachment;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper.OwnedLine;
import ai.neargo.shop.food.mapper.FoodMappers.CoreOrderBindingMapper;
import ai.neargo.shop.food.mapper.FoodMappers.GuestSessionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenEventMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenTaskMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnActionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOccupancyMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOperationMapper;
import ai.neargo.shop.food.mapper.FoodReturnAmendmentMapper;
import ai.neargo.shop.food.policy.OrderedSummary;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Closing;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BinaryOperator;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 一桌从开台到收款的操作记录（TDD-餐饮整桌操作记录与取消结帐提醒 §2）。只读，逐张表读完在内存里合并：一桌的记录不多。
 *
 * <p>菜跟着现在所在的预点单走：移来的菜，早先的下单、出品、退菜都查得到，带上原来那张单与当时的桌。
 *
 * <p>各表写时间的口径不同（本机时区与 UTC 都有），在这里统一换成时刻；不换就合并，先后会错开时区的小时数。
 */
public final class TableRecords {
    private static final Logger LOG = LoggerFactory.getLogger(TableRecords.class);
    /** 先付第一单下单到占用开始之间最多隔多久（待付单的期限远小于它）。 */
    private static final Duration LONGEST = Duration.ofDays(1);
    private static final Set<String> MOVES = Set.of("CHECK_BATCH_MOVE", "CHECK_LINE_MOVE");
    private static final Set<String> GIFTS = Set.of(CheckGiftServiceImpl.GIFT, CheckGiftServiceImpl.REVOKE);
    /** 合并、按份拆：两张帐单各有一条，明细里写着从哪桌到哪桌、有哪些菜。 */
    private static final Set<String> REGROUPS = Set.of(CheckRegroupServiceImpl.MERGE, CheckRegroupServiceImpl.SPLIT);
    private static final Set<String> STEPS = Set.of("START", "READY", "SERVE");
    private static final Set<String> TABLE_MOVES = Set.of("TRANSFER", "COMBINE_TABLES");
    /** 记了没收多少钱的：作废已放台的帐单，后付外带没收款先交餐、作废。 */
    private static final Set<String> UNPAID = Set.of("CANCEL", PickupReceipts.RELEASE, PickupReceipts.CANCEL);
    private static final Comparator<TableRecordVO> LATEST_FIRST =
            Comparator.comparing(TableRecordVO::occurredAt).thenComparing(TableRecordVO::recordNo).reversed();

    /** 预点单、桌台、批次一侧。 */
    public record Orders(CheckMapper checks, TableMapper tables, TableOccupancyMapper occupancies,
            TableOperationMapper operations, OperationReceiptMapper receipts, OrderBatchMapper batches,
            OrderLineMapper lines, CoreOrderBindingMapper bindings, CheckCartMapper carts,
            GuestSessionMapper sessions) {
    }

    /** 出品、退菜、结帐一侧。 */
    public record Followups(KitchenTaskMapper tasks, KitchenEventMapper events, ReturnMapper returns,
            ReturnItemMapper returnItems, ReturnActionMapper returnActions, FoodReturnAmendmentMapper approvals,
            SettlementMapper settlements) {
    }

    private final Orders orders;
    private final Followups followups;
    private final TableOccupancyOperations tableOps;
    private final ObjectMapper json;

    public TableRecords(Orders orders, Followups followups, TableOccupancyOperations tableOps, ObjectMapper json) {
        this.orders = orders;
        this.followups = followups;
        this.tableOps = tableOps;
        this.json = json;
    }

    private Supplier<IndustryStoreOrderPort> storeOrders = () -> null;

    /** 装上后，收款、取消写得出是谁：人在零售，行业库没有（零售-门店订单收款与取消记录只读接口） */
    public TableRecords withStoreOrders(Supplier<IndustryStoreOrderPort> storeOrders) {
        this.storeOrders = storeOrders;
        return this;
    }

    public PageData<TableRecordVO> list(String entity, String store, TableCommands.RecordList query) {
        if (entity == null || store == null || query == null || blank(query.checkNo()) == blank(query.batchNo()))
            throw BizException.of(ErrorCode.BAD_REQUEST);
        int page = query.page() == null ? 1 : query.page();
        int size = query.size() == null ? 20 : query.size();
        if (page < 1 || size < 1 || size > 100) throw BizException.of(ErrorCode.BAD_REQUEST);
        return DataScopeContext.executeWithoutScope(() -> {
            var reading = new Reading(entity, store, Boolean.TRUE.equals(query.includeCart()));
            if (blank(query.batchNo())) reading.check(query.checkNo());
            else reading.prepaid(query.batchNo());
            var all = reading.rows.values().stream().sorted(LATEST_FIRST).toList();
            long skip = (long) (page - 1) * size;
            return PageData.of(all.stream().skip(skip).limit(size).toList(), all.size(), page, size);
        });
    }

    /** 一次查询。 */
    private final class Reading {
        private final String entity;
        private final String store;
        private final boolean includeCart;
        private final Map<String, TableRecordVO> rows = new LinkedHashMap<>();
        private final Set<String> customers = new HashSet<>();
        private final Map<String, FnbOrderBatch> batches = new LinkedHashMap<>();
        private final Map<String, FnbOrderLine> lines = new HashMap<>();
        private final Map<String, Map<String, String>> titles = new HashMap<>();
        private final Map<String, List<FnbTableOccupancy>> seats = new HashMap<>();
        private final Map<String, String> codes = new HashMap<>();
        /** 现在归这一桌的菜：批次 → 菜。 */
        private final Map<String, Set<String>> mine = new LinkedHashMap<>();
        /** 后付外带收清的时刻。 */
        private final Map<String, Instant> collected = new HashMap<>();
        private String checkNo;

        private Reading(String entity, String store, boolean includeCart) {
            this.entity = entity;
            this.store = store;
            this.includeCart = includeCart;
        }

        private void check(String number) {
            var check = orders.checks().selectOne(Wrappers.<FnbCheck>lambdaQuery()
                    .eq(FnbCheck::getEntityNo, entity)
                    .eq(FnbCheck::getStoreNo, store)
                    .eq(FnbCheck::getCheckNo, number));
            if (check == null) throw BizException.of(ErrorCode.NOT_FOUND);
            checkNo = number;
            for (OwnedLine line : orders.checks().owned(entity, store, number)) {
                var owned = mine.computeIfAbsent(line.batchNo(), ignored -> new HashSet<>());
                if (line.foodLineNo() != null) owned.add(line.foodLineNo());
            }
            var attached = orders.checks().attachments(entity, number, mine.keySet(),
                    mine.values().stream().flatMap(Set::stream).toList());
            var moves = attached.stream().map(Attachment::operationNo).collect(Collectors.toSet());
            var receipts = receipts("CHECK", List.of(number));
            receipts.stream().filter(r -> MOVES.contains(r.getAction())).map(FnbOperationReceipt::getOperationNo)
                    .forEach(moves::add);
            if (!moves.isEmpty()) attached = orders.checks().attachmentsOf(entity, moves);
            var regrouped = receipts.stream().filter(r -> REGROUPS.contains(r.getAction()))
                    .flatMap(r -> tree(r.getResultJson()).path("items").valueStream())
                    .map(item -> item.path("batchNo").asString());
            load(Stream.of(mine.keySet().stream(), attached.stream().map(Attachment::batchNo), regrouped)
                    .flatMap(s -> s).toList());
            var carts = orders.carts().selectList(Wrappers.<FnbCheckCart>lambdaQuery()
                    .eq(FnbCheckCart::getEntityNo, entity)
                    .eq(FnbCheckCart::getStoreNo, store)
                    .eq(FnbCheckCart::getCheckNo, number));
            guests(orders.sessions().selectList(Wrappers.<FnbGuestSession>lambdaQuery()
                    .eq(FnbGuestSession::getEntityNo, entity)
                    .eq(FnbGuestSession::getStoreNo, store)
                    .eq(FnbGuestSession::getCheckNo, number)));
            checkReceipts(receipts, attached);
            moved(attached);
            if ("CLOSED".equals(check.getStatus()) && check.getClosedAt() != null)
                released(seats(number).stream().filter(s -> "CLEARED".equals(s.getEndReason())
                        && !s.getEndedAt().isBefore(check.getClosedAt()) && !clearedByStaff(s)).toList());
            cleaned(seats(number));
            cart(carts);
            served();
            settlements(List.of(DiningPostpayCheckout.QUOTE_PREFIX + number), List.of(), UtcTime.instant(check.getClosedAt()));
        }

        /** 先付、外带没有预点单：先付桌是同一桌客人的几批，外带就是这一批。 */
        private void prepaid(String number) {
            var first = orders.batches().selectOne(Wrappers.<FnbOrderBatch>lambdaQuery()
                    .eq(FnbOrderBatch::getEntityNo, entity)
                    .eq(FnbOrderBatch::getStoreNo, store)
                    .eq(FnbOrderBatch::getBatchNo, number));
            if (first == null || first.getCheckNo() != null) throw BizException.of(ErrorCode.NOT_FOUND);
            var seat = "DINE_IN".equals(first.getFulfillment()) ? seat(first) : null;
            load(seat == null ? List.of(number) : party(seat, number));
            for (var line : lines.values())
                mine.computeIfAbsent(line.getBatchNo(), ignored -> new HashSet<>()).add(line.getFoodLineNo());
            batches.keySet().forEach(no -> mine.computeIfAbsent(no, ignored -> new HashSet<>()));
            var carts = batches.values().stream().map(FnbOrderBatch::getCartNo).filter(Objects::nonNull).toList();
            var opened = carts.isEmpty() ? List.<FnbCheckCart>of()
                    : orders.carts().selectList(Wrappers.<FnbCheckCart>lambdaQuery()
                            .eq(FnbCheckCart::getEntityNo, entity)
                            .eq(FnbCheckCart::getStoreNo, store)
                            .in(FnbCheckCart::getCartNo, carts));
            var sessions = opened.stream().map(FnbCheckCart::getSessionNo).filter(Objects::nonNull).toList();
            if (!sessions.isEmpty()) guests(orders.sessions().selectList(Wrappers.<FnbGuestSession>lambdaQuery()
                    .eq(FnbGuestSession::getEntityNo, entity)
                    .eq(FnbGuestSession::getStoreNo, store)
                    .in(FnbGuestSession::getSessionNo, sessions)));
            if (seat != null) seated(seat);
            cart(opened);
            served();
            var bindings = bindings();
            settlements(batches.keySet().stream().map(DiningPostpayCheckout.BATCH_PREFIX::concat).toList(),
                    bindings.stream().map(FnbCoreOrderBinding::getPaymentRootNo).filter(Objects::nonNull).distinct()
                            .toList(), null);
            var storeOrderOf = bindings.stream().filter(b -> b.getStoreOrderNo() != null
                            && "PREPAY".equals(batches.get(b.getBatchNo()).getPayMode()))
                    .collect(Collectors.toMap(FnbCoreOrderBinding::getBatchNo, FnbCoreOrderBinding::getStoreOrderNo,
                            (a, b) -> a));
            var closings = closings(storeOrderOf.values());
            for (var batch : batches.values()) {
                if (!"PREPAY".equals(batch.getPayMode())) continue;
                var closing = closings.get(storeOrderOf.get(batch.getBatchNo()));
                var order = OrderedSummary.read(batch.getFrozenRequest());
                if (batch.getAcceptedAt() != null)
                    closed("PAY:" + batch.getBatchNo(), Closing.PAID, "PAID", closing, UtcTime.instant(batch.getAcceptedAt()),
                            order.quotedAmountMinor(), order.currency());
                else
                    // 没付就撤掉的：行业库只剩批次的状态，谁撤的、为什么都在零售
                    closed("WITHDRAWN:" + batch.getBatchNo(), Closing.CANCELLED, "CANCEL_PLACEMENT", closing, null,
                            order.quotedAmountMinor(), order.currency());
            }
        }

        // ---- 先付桌 ----

        /** 这一批坐的是哪一段占用：换过桌的按换桌记录，没换过的取那张桌下单时或之后最早的一段。 */
        private FnbTableOccupancy seat(FnbOrderBatch batch) {
            String table = PrepayDiningBatches.tableOf(batch);
            if (table == null) return null;
            var stays = orders.occupancies().selectList(Wrappers.<FnbTableOccupancy>lambdaQuery()
                    .eq(FnbTableOccupancy::getEntityNo, entity)
                    .eq(FnbTableOccupancy::getTableNo, table)
                    .eq(FnbTableOccupancy::getSourceKind, FnbTableOccupancy.PREPAY)
                    .and(w -> w.isNull(FnbTableOccupancy::getEndedAt)
                            .or().ge(FnbTableOccupancy::getEndedAt, batch.getCreatedAt()))
                    .orderByAsc(FnbTableOccupancy::getStartedAt)
                    .orderByAsc(FnbTableOccupancy::getId));
            var numbers = stays.stream().map(FnbTableOccupancy::getOccupancyNo).toList();
            var arrived = tableOps.transfersOf(entity, numbers).stream()
                    .filter(m -> m.batchNos().contains(batch.getBatchNo()) && numbers.contains(m.toOccupancyNo()))
                    .max(Comparator.comparing(TableOccupancyOperations.PrepayTransfer::movedAt));
            // 没付成的单不能算到下一桌客人头上：占用要在它下单或付清之前就开始，或就是它开的
            return stays.stream()
                    .filter(s -> arrived.isPresent() ? arrived.get().toOccupancyNo().equals(s.getOccupancyNo())
                            : batch.getBatchNo().equals(s.getSourceNo())
                                    || !s.getStartedAt().isAfter(Objects.requireNonNullElse(batch.getAcceptedAt(),
                                            batch.getCreatedAt())))
                    .findFirst().orElse(null);
        }

        /** 同一段占用里的全部批次。 */
        private List<String> party(FnbTableOccupancy seat, String asked) {
            var near = orders.batches().selectList(Wrappers.<FnbOrderBatch>lambdaQuery()
                    .eq(FnbOrderBatch::getEntityNo, entity)
                    .eq(FnbOrderBatch::getStoreNo, store)
                    .eq(FnbOrderBatch::getPayMode, "PREPAY")
                    .eq(FnbOrderBatch::getFulfillment, "DINE_IN")
                    .isNull(FnbOrderBatch::getCheckNo)
                    .and(w -> w.eq(FnbOrderBatch::getTableNo, seat.getTableNo()).or().isNull(FnbOrderBatch::getTableNo))
                    .ge(FnbOrderBatch::getCreatedAt, seat.getStartedAt().minus(LONGEST))
                    .le(seat.getEndedAt() != null, FnbOrderBatch::getCreatedAt, seat.getEndedAt()));
            var result = new ArrayList<>(List.of(asked));
            for (var batch : near) {
                if (batch.getBatchNo().equals(asked)
                        || !seat.getTableNo().equals(PrepayDiningBatches.tableOf(batch))) continue;
                var its = seat(batch);
                if (its != null && its.getOccupancyNo().equals(seat.getOccupancyNo())) result.add(batch.getBatchNo());
            }
            return result;
        }

        /** 坐下与每次换桌：从现在这段占用往回找。 */
        private void seated(FnbTableOccupancy seat) {
            var earliest = seat;
            if ("EXPIRED".equals(seat.getEndReason())) released(List.of(seat));
            cleaned(List.of(seat));
            var seen = new HashSet<String>();
            while (seen.add(earliest.getOccupancyNo())) {
                String number = earliest.getOccupancyNo();
                var move = tableOps.transfersOf(entity, List.of(number)).stream()
                        .filter(m -> number.equals(m.toOccupancyNo())).findFirst().orElse(null);
                if (move == null) break;
                var operation = orders.operations().selectOne(Wrappers.<FnbTableOperation>lambdaQuery()
                        .eq(FnbTableOperation::getEntityNo, entity)
                        .eq(FnbTableOperation::getOperationNo, move.operationNo()));
                add("MOVE:" + move.operationNo(), "TRANSFER", UtcTime.instant(move.movedAt()), kind(move.operatorNo()),
                        move.operatorNo(), operation == null ? null : operation.getReason(), null, null, null, null,
                        code(List.of(move.fromTableNo())), code(List.of(move.toTableNo())));
                var before = orders.occupancies().selectOne(Wrappers.<FnbTableOccupancy>lambdaQuery()
                        .eq(FnbTableOccupancy::getEntityNo, entity)
                        .eq(FnbTableOccupancy::getOccupancyNo, move.fromOccupancyNo()));
                if (before == null) break;
                cleaned(List.of(before));
                earliest = before;
            }
            add("SEAT:" + earliest.getOccupancyNo(), "SEATED", UtcTime.instant(earliest.getStartedAt()), SYSTEM, null, null, null,
                    null, null, null, null, code(List.of(earliest.getTableNo())));
        }

        private List<FnbCoreOrderBinding> bindings() {
            return batches.isEmpty() ? List.of() : orders.bindings().selectList(
                            Wrappers.<FnbCoreOrderBinding>lambdaQuery()
                                    .eq(FnbCoreOrderBinding::getEntityNo, entity)
                                    .in(FnbCoreOrderBinding::getBatchNo, batches.keySet()));
        }

        // ---- 预点单 ----

        private void checkReceipts(List<FnbOperationReceipt> receipts, List<Attachment> attached) {
            var known = attached.stream().map(Attachment::operationNo).collect(Collectors.toSet());
            var tables = tableMoves();
            for (var row : receipts) {
                // 移菜由归属表那一侧出，带得出移到哪；对不上归属表的才照记录出
                if (MOVES.contains(row.getAction()) && known.contains(row.getOperationNo())) continue;
                if (REGROUPS.contains(row.getAction())) {
                    regrouped(row);
                    continue;
                }
                var moved = TABLE_MOVES.contains(row.getAction()) ? tables.get(row.getOperationNo()) : null;
                receipt(row, false, null, moved == null ? null : moved.from(), moved == null ? null : moved.to());
            }
        }

        /** 合并、按份拆：两桌看到的是同一次操作，编号也一样。 */
        private void regrouped(FnbOperationReceipt row) {
            var detail = tree(row.getResultJson());
            String source = detail.path("sourceCheckNo").asString(), target = detail.path("targetCheckNo").asString();
            var at = local(row.getCreatedAt());
            add("OP:" + detail.path("operationNo").asString(), row.getAction(), at, kind(row.getOperatorNo()),
                    row.getOperatorNo(), row.getReason(), items(given(row)), null, null,
                    source.equals(checkNo) ? null : source, tablesAt(source, at), tablesAt(target, at));
        }

        private record Moved(String from, String to) {
        }

        /** 换桌、并桌前后各是哪几张桌：每次操作记了做完之后的桌，之前的取上一次的，第一次取开台时的。 */
        private Map<String, Moved> tableMoves() {
            var operations = orders.operations().selectList(Wrappers.<FnbTableOperation>lambdaQuery()
                    .eq(FnbTableOperation::getEntityNo, entity)
                    .eq(FnbTableOperation::getStoreNo, store)
                    .eq(FnbTableOperation::getCheckNo, checkNo)
                    .ne(FnbTableOperation::getStatus, "FAILED")
                    .orderByAsc(FnbTableOperation::getId));
            var stays = seats(checkNo);
            var opened = stays.stream().map(FnbTableOccupancy::getStartedAt).min(Comparator.naturalOrder()).orElse(null);
            var before = stays.stream().filter(s -> s.getStartedAt().equals(opened))
                    .map(FnbTableOccupancy::getTableNo).toList();
            var result = new HashMap<String, Moved>();
            for (var row : operations) {
                var after = new ArrayList<String>();
                tree(row.getTargetScope()).path("tableNos").forEach(no -> after.add(no.asString()));
                if (after.isEmpty()) continue;
                result.put(row.getOperationNo(), new Moved(code(before), code(after)));
                before = after;
            }
            return result;
        }

        /** 移菜、移批次：一次操作一条，两边的桌都带上。 */
        private void moved(List<Attachment> attached) {
            if (attached.isEmpty()) return;
            var sources = new HashSet<String>();
            var receipts = orders.receipts().selectList(Wrappers.<FnbOperationReceipt>lambdaQuery()
                            .eq(FnbOperationReceipt::getEntityNo, entity)
                            .eq(FnbOperationReceipt::getStoreNo, store)
                            .eq(FnbOperationReceipt::getObjectType, "CHECK")
                            .in(FnbOperationReceipt::getOperationNo,
                                    attached.stream().map(Attachment::operationNo).collect(Collectors.toSet())))
                    .stream().collect(Collectors.toMap(FnbOperationReceipt::getOperationNo, r -> r, (a, b) -> a));
            for (var group : attached.stream().collect(Collectors.groupingBy(Attachment::operationNo)).values()) {
                var first = group.getFirst();
                var receipt = receipts.get(first.operationNo());
                // 并桌：这桌自己有一条的已经列了；再移到第三桌的菜从这里带出来
                if (receipt != null && REGROUPS.contains(receipt.getAction())) {
                    sources.add(receipt.getObjectNo());
                    regrouped(receipt);
                    continue;
                }
                String source = receipt == null ? null : receipt.getObjectNo();
                if (source != null && !source.equals(checkNo)) sources.add(source);
                var at = UtcTime.instant(first.attachedAt());
                boolean dishes = first.foodLineNo() != null;
                var items = dishes ? items(group.stream().map(Attachment::foodLineNo).toList())
                        : items(group.stream().flatMap(a -> linesOf(a.batchNo())).toList());
                add("MOVE:" + first.operationNo(), dishes ? "CHECK_LINE_MOVE" : "CHECK_BATCH_MOVE", at,
                        kind(first.createdBy()), first.createdBy(), receipt == null ? null : receipt.getReason(), items,
                        null, null, source == null || source.equals(checkNo) ? null : source,
                        source == null ? null : tablesAt(source, at), tablesAt(first.checkNo(), at));
            }
            // 移来的菜早先在原来那桌赠过、撤过的
            for (var row : receipts("CHECK", sources))
                if (GIFTS.contains(row.getAction()) && given(row).keySet().stream()
                        .anyMatch(no -> mine.values().stream().anyMatch(own -> own.contains(no)))) receipt(row, false, null,
                                tablesAt(row.getObjectNo(), local(row.getCreatedAt())), null);
        }

        /** 赠菜、合并、按份拆记录里的菜与份数 */
        private Map<String, BigDecimal> given(FnbOperationReceipt row) {
            var result = new LinkedHashMap<String, BigDecimal>();
            for (var item : tree(row.getResultJson()).path("items"))
                result.merge(item.path("foodLineNo").asString(), item.path("qty").decimalValue(), BigDecimal::add);
            return result;
        }

        // ---- 两种桌共用 ----

        /** 付清或用餐到时，系统把桌转成待清：没有操作记录，从占用历史看。店员自己放台的在帐单的操作记录里。 */
        private void released(List<FnbTableOccupancy> stays) {
            if (stays.isEmpty()) return;
            var last = stays.stream().max(Comparator.comparing(FnbTableOccupancy::getEndedAt)).orElseThrow();
            add("LEFT:" + last.getOccupancyNo(), "TABLE_RELEASED", UtcTime.instant(last.getEndedAt()), SYSTEM, null, null, null,
                    null, null, null, code(stays.stream().map(FnbTableOccupancy::getTableNo).toList()), null);
        }

        /** 店员确认清台：记在桌上、不带单号，取每张桌腾出来之后的第一次。待清的桌不清台坐不了下一桌，不会认错。 */
        private void cleaned(List<FnbTableOccupancy> stays) {
            for (var stay : stays) {
                if (stay.getEndedAt() == null || "COMPENSATED".equals(stay.getEndReason())) continue;
                var row = cleanedAfter(stay);
                if (row != null) receipt(row, false, null, code(List.of(stay.getTableNo())), null);
            }
        }

        /** 占用是店员清台时结束的：两者在同一个事务，差几毫秒。 */
        private boolean clearedByStaff(FnbTableOccupancy stay) {
            var row = cleanedAfter(stay);
            return row != null && !row.getCreatedAt().isAfter(RowTimes.local(UtcTime.instant(stay.getEndedAt()).plusSeconds(1)));
        }

        private FnbOperationReceipt cleanedAfter(FnbTableOccupancy stay) {
            return orders.receipts().selectOne(Wrappers.<FnbOperationReceipt>lambdaQuery()
                    .eq(FnbOperationReceipt::getEntityNo, entity)
                    .eq(FnbOperationReceipt::getStoreNo, store)
                    .eq(FnbOperationReceipt::getObjectType, "TABLE")
                    .eq(FnbOperationReceipt::getObjectNo, stay.getTableNo())
                    .eq(FnbOperationReceipt::getAction, "CLEAN_TABLE")
                    // 付过钱的客人离开时，占用结束与清台在同一个事务，差几毫秒
                    .ge(FnbOperationReceipt::getCreatedAt, RowTimes.local(UtcTime.instant(stay.getEndedAt()).minusSeconds(1)))
                    .orderByAsc(FnbOperationReceipt::getCreatedAt)
                    .orderByAsc(FnbOperationReceipt::getId)
                    .last("LIMIT 1"));
        }

        private void served() {
            if (mine.isEmpty()) return;
            for (var batch : batches.values()) {
                if (!mine.containsKey(batch.getBatchNo())) continue;
                boolean staff = "MERCHANT".equals(batch.getActorRealm());
                boolean whole = linesOf(batch.getBatchNo()).allMatch(mine.get(batch.getBatchNo())::contains);
                var amount = OrderedSummary.read(batch.getFrozenRequest());
                var at = UtcTime.instant(batch.getCreatedAt());
                add("BATCH:" + batch.getBatchNo(), "PLACE_ORDER", at, staff ? STAFF : CUSTOMER, batch.getOperatorNo(),
                        null, items(mine.get(batch.getBatchNo())), whole ? amount.quotedAmountMinor() : null,
                        whole ? amount.currency() : null, origin(batch), originTable(batch, at), null);
            }
            for (var row : receipts("ORDER_BATCH", mine.keySet())) {
                // 收清那条记的是发起结帐的人，不是收款的人；收款另从结帐单出
                if (PickupReceipts.COLLECTED.equals(row.getAction())) {
                    collected.put(row.getObjectNo(), UtcTime.instant(row.getCreatedAt()));
                    continue;
                }
                // 上菜报给零售的记录，不是谁做的操作
                if (HandoverReports.REPORTED.equals(row.getAction())) continue;
                receipt(row, true, batches.get(row.getObjectNo()), null, null);
            }
            kitchen();
            returns();
        }

        private void kitchen() {
            var numbers = mine.values().stream().flatMap(Set::stream).toList();
            if (numbers.isEmpty()) return;
            var tasks = followups.tasks().selectList(Wrappers.<FnbKitchenTask>lambdaQuery()
                            .eq(FnbKitchenTask::getEntityNo, entity)
                            .in(FnbKitchenTask::getFoodLineNo, numbers))
                    .stream().collect(Collectors.toMap(FnbKitchenTask::getTaskNo, t -> t));
            if (tasks.isEmpty()) return;
            var happened = followups.events().selectList(Wrappers.<FnbKitchenEvent>lambdaQuery()
                    .eq(FnbKitchenEvent::getEntityNo, entity)
                    .in(FnbKitchenEvent::getTaskNo, tasks.keySet()));
            var done = happened.stream().collect(Collectors.groupingBy(
                    row -> tasks.get(row.getTaskNo()).getFoodLineNo(),
                    Collectors.mapping(FnbKitchenEvent::getAction, Collectors.toSet())));
            for (var row : oncePerDish(happened, tasks)) {
                var line = lines.get(tasks.get(row.getTaskNo()).getFoodLineNo());
                var batch = batches.get(line.getBatchNo());
                if (repeated(row.getAction(), done.get(line.getFoodLineNo()), batch)) continue;
                var at = UtcTime.instant(row.getCreatedAt());
                add("KITCHEN:" + row.getEventNo(), row.getAction(), at, kind(row.getCreatedBy()), row.getCreatedBy(),
                        row.getReason(), List.of(new Item(title(line), row.getQty())), null, null, origin(batch),
                        originTable(batch, at), null);
            }
        }

        /**
         * 一道菜分给几个工位、几道工序时，后厨每个任务各记一笔：开始只留最早动手的那个任务，做好、上菜只留最后完成的那个。
         * 重做另开一张单，单独算；其余动作照记。
         */
        private static List<FnbKitchenEvent> oncePerDish(List<FnbKitchenEvent> events,
                Map<String, FnbKitchenTask> tasks) {
            var order = Comparator.comparing(FnbKitchenEvent::getCreatedAt).thenComparing(FnbKitchenEvent::getEventNo);
            var kept = new HashMap<List<String>, FnbKitchenEvent>();
            for (var row : events)
                if (STEPS.contains(row.getAction())) kept.merge(step(row, tasks), row, "START".equals(row.getAction())
                        ? BinaryOperator.minBy(order) : BinaryOperator.maxBy(order));
            return events.stream().filter(row -> !STEPS.contains(row.getAction())
                    || kept.get(step(row, tasks)).getTaskNo().equals(row.getTaskNo())).toList();
        }

        private static List<String> step(FnbKitchenEvent row, Map<String, FnbKitchenTask> tasks) {
            var task = tasks.get(row.getTaskNo());
            return Arrays.asList(task.getFoodLineNo(), task.getTicketNo(), row.getAction());
        }

        /** 上一次菜后厨记了好几笔（做好端走、交接、整批交接完）：堂食只留「上菜」，外带只留「交餐」。 */
        private boolean repeated(String action, Set<String> done, FnbOrderBatch batch) {
            return switch (action) {
                case "HANDOVER" -> done.contains("CUSTODY_HANDOVER");
                case "CUSTODY_HANDOVER" -> "DINE_IN".equals(batch.getFulfillment()) && done.contains("SERVE");
                case "SERVE" -> !"DINE_IN".equals(batch.getFulfillment()) && done.contains("CUSTODY_HANDOVER");
                default -> false;
            };
        }

        private void returns() {
            var heads = followups.returns().selectList(Wrappers.<FnbReturn>lambdaQuery()
                    .eq(FnbReturn::getEntityNo, entity)
                    .eq(FnbReturn::getStoreNo, store)
                    .in(FnbReturn::getBatchNo, mine.keySet()));
            if (heads.isEmpty()) return;
            var numbers = heads.stream().map(FnbReturn::getReturnNo).toList();
            var asked = followups.returnItems().selectList(Wrappers.<FnbReturnItem>lambdaQuery()
                            .eq(FnbReturnItem::getEntityNo, entity)
                            .in(FnbReturnItem::getReturnNo, numbers))
                    .stream().collect(Collectors.groupingBy(FnbReturnItem::getReturnNo));
            var shown = new HashMap<String, FnbReturn>();
            var dishes = new HashMap<String, List<Item>>();
            for (var row : heads) {
                var own = asked.getOrDefault(row.getReturnNo(), List.of()).stream()
                        .filter(i -> mine.get(row.getBatchNo()).contains(i.getFoodLineNo())).toList();
                // 退的是同一批里留在别桌的菜
                if (own.isEmpty() && asked.containsKey(row.getReturnNo())) continue;
                shown.put(row.getReturnNo(), row);
                dishes.put(row.getReturnNo(), own.stream()
                        .map(i -> new Item(title(lines.get(i.getFoodLineNo())), i.getQty())).toList());
                returned(row, "RETURN:" + row.getReturnNo(), "RETURN_REQUEST", UtcTime.instant(row.getCreatedAt()),
                        row.getCreatedBy(), row.getReason(), dishes);
            }
            if (shown.isEmpty()) return;
            for (var row : followups.returnActions().selectList(Wrappers.<FnbReturnAction>lambdaQuery()
                    .eq(FnbReturnAction::getEntityNo, entity)
                    .eq(FnbReturnAction::getStoreNo, store)
                    .in(FnbReturnAction::getReturnNo, shown.keySet())))
                returned(shown.get(row.getReturnNo()), "RETURN_ACTION:" + row.getOperationNo(),
                        "RETURN_" + row.getAction(),
                        // 后厨处理那一步按本机时区写，其余动作按 UTC
                        ReturnKitchenClaims.HANDLED.equals(row.getAction()) ? local(row.getCreatedAt())
                                : UtcTime.instant(row.getCreatedAt()), row.getOperatorNo(), row.getReason(), dishes);
            for (var row : followups.approvals().selectList(Wrappers.<FnbReturnAmendment>lambdaQuery()
                    .eq(FnbReturnAmendment::getEntityNo, entity)
                    .eq(FnbReturnAmendment::getStoreNo, store)
                    .in(FnbReturnAmendment::getReturnNo, shown.keySet()))) {
                var head = shown.get(row.getReturnNo());
                returned(head, "RETURN_APPROVAL:" + row.getApprovalNo(), "RETURN_APPROVE",
                        local(row.getCreatedAt()), row.getActorNo(),
                        text(tree(row.getRequestSnapshot()).path("reason")), dishes);
            }
        }

        private void returned(FnbReturn head, String no, String action, Instant at, String actor, String reason,
                Map<String, List<Item>> dishes) {
            var batch = batches.get(head.getBatchNo());
            add(no, action, at, kind(actor), actor, reason, dishes.get(head.getReturnNo()), null, null, origin(batch),
                    originTable(batch, at), null);
        }

        /**
         * 零售记的各张单怎么结束的：门店订单号 → 谁收清、谁取消。零售没接上、版本旧、一时连不上都当没有：
         * 记录照出，只是不知道是谁。
         */
        private Map<String, Closing> closings(Collection<String> storeOrderNos) {
            var port = storeOrders.get();
            if (port == null || storeOrderNos.isEmpty()) return new HashMap<>();
            try {
                return port.closings(entity, store, storeOrderNos.stream().distinct().toList()).stream()
                        .collect(Collectors.toMap(Closing::storeOrderNo, c -> c, (a, b) -> a));
            } catch (RuntimeException unavailable) {
                LOG.warn("[food] 查不到谁收款、谁取消，操作记录不带人：{}", storeOrderNos, unavailable);
                return new HashMap<>();
            }
        }

        /**
         * 一张单收清或取消的那一行：人、时间取零售的；零售没有这张单，或说的不是同一回事，时间用 {@code fallback}、人留空
         * （时间也没有就不出这一行），不拿发起结帐的人顶替。
         */
        private void closed(String no, String expected, String action, Closing closing, Instant fallback, Long amount,
                String currency) {
            boolean known = closing != null && expected.equals(closing.action());
            var actor = known ? closing.actor() : null;
            boolean staff = actor != null && STAFF.equals(actor.kind());
            // 系统、顾客取消时零售写的原因是代码，不是给人看的
            add(no, action, known ? Instant.ofEpochMilli(closing.occurredAt()) : fallback,
                    actor == null ? null : actor.kind(), staff ? actor.no() : null, staff ? closing.reason() : null, null,
                    amount, currency, null, null, null);
        }

        /** 结帐：发起的人在结帐单上；取消、收款的人在零售。 */
        private void settlements(List<String> quotes, List<String> roots, Instant closedAt) {
            var query = Wrappers.<FnbSettlement>lambdaQuery()
                    .eq(FnbSettlement::getEntityNo, entity)
                    .eq(FnbSettlement::getStoreNo, store);
            if (roots.isEmpty()) query.in(FnbSettlement::getQuoteRef, quotes);
            else query.and(w -> w.in(FnbSettlement::getQuoteRef, quotes)
                    .or().in(FnbSettlement::getCoreCashierRef, roots));
            var found = followups.settlements().selectList(query);
            var closings = closings(found.stream().filter(row -> !prepaid(row) && row.getCoreCashierRef() != null
                    && Set.of("CANCELLED", "SETTLED").contains(row.getStatus()))
                    .map(FnbSettlement::getCoreCashierRef).toList());
            for (var row : found) {
                boolean customer = row.getBuyerNo() != null && row.getBuyerNo().equals(row.getCreatedBy());
                // 先付当面收清时系统会取消顾客没付的那张，不是谁取消的；付清另按受理时间出
                boolean prepaid = prepaid(row);
                if (prepaid && "CANCELLED".equals(row.getStatus())) continue;
                add("CHECKOUT:" + row.getSettlementNo(), "CHECKOUT_START", UtcTime.instant(row.getCreatedAt()),
                        customer ? CUSTOMER : kind(row.getCreatedBy()), row.getCreatedBy(), null, null,
                        row.getDueAmount(), row.getCurrency(), null, null, null);
                if (prepaid) continue;
                // 零售没有时才用：结帐单的更新时间只是大约，补做收尾会再改一次。付清有更准的就用更准的
                var ended = local(row.getUpdatedAt());
                var paidAt = closedAt != null ? closedAt : collected.getOrDefault(
                        row.getQuoteRef().replaceFirst("^" + DiningPostpayCheckout.BATCH_PREFIX, ""), ended);
                var closing = closings.get(row.getCoreCashierRef());
                if ("CANCELLED".equals(row.getStatus()))
                    closed("CHECKOUT_CANCEL:" + row.getSettlementNo(), Closing.CANCELLED, "CHECKOUT_CANCEL", closing,
                            ended, row.getDueAmount(), row.getCurrency());
                else if ("SETTLED".equals(row.getStatus()))
                    closed("PAY:" + row.getSettlementNo(), Closing.PAID, "PAID", closing, paidAt, row.getDueAmount(),
                            row.getCurrency());
            }
        }

        private static boolean prepaid(FnbSettlement row) {
            return !row.getQuoteRef().startsWith(DiningPostpayCheckout.QUOTE_PREFIX)
                    && !row.getQuoteRef().startsWith(DiningPostpayCheckout.BATCH_PREFIX);
        }

        private void cart(List<FnbCheckCart> carts) {
            if (!includeCart || carts.isEmpty()) return;
            for (var row : receipts("CHECK_CART", carts.stream().map(FnbCheckCart::getCartNo).toList()))
                receipt(row, false, null, null, null);
        }

        private void guests(List<FnbGuestSession> sessions) {
            for (var guest : sessions) {
                customers.add(guest.getSessionNo());
                if (guest.getBuyerNo() != null) customers.add(guest.getBuyerNo());
            }
            if (!sessions.isEmpty())
                for (var row : receipts("GUEST_SESSION", sessions.stream().map(FnbGuestSession::getSessionNo).toList()))
                    receipt(row, false, null, null, null);
        }

        // ---- 取数 ----

        private List<FnbOperationReceipt> receipts(String type, Collection<String> numbers) {
            return numbers.isEmpty() ? List.of() : orders.receipts().selectList(
                    Wrappers.<FnbOperationReceipt>lambdaQuery()
                            .eq(FnbOperationReceipt::getEntityNo, entity)
                            .eq(FnbOperationReceipt::getStoreNo, store)
                            .eq(FnbOperationReceipt::getObjectType, type)
                            .in(FnbOperationReceipt::getObjectNo, numbers));
        }

        private void load(Collection<String> numbers) {
            if (numbers.isEmpty()) return;
            orders.batches().selectList(Wrappers.<FnbOrderBatch>lambdaQuery()
                            .eq(FnbOrderBatch::getEntityNo, entity)
                            .eq(FnbOrderBatch::getStoreNo, store)
                            .in(FnbOrderBatch::getBatchNo, new HashSet<>(numbers)))
                    .forEach(b -> {
                        batches.put(b.getBatchNo(), b);
                        titles.put(b.getBatchNo(), OrderedSummary.titles(b.getFrozenRequest()));
                        if (!"MERCHANT".equals(b.getActorRealm()))
                            Stream.of(b.getBuyerNo(), b.getOperatorNo()).filter(Objects::nonNull).forEach(customers::add);
                    });
            if (batches.isEmpty()) return;
            orders.lines().selectList(Wrappers.<FnbOrderLine>lambdaQuery()
                            .eq(FnbOrderLine::getEntityNo, entity)
                            .in(FnbOrderLine::getBatchNo, batches.keySet())
                            .orderByAsc(FnbOrderLine::getId))
                    .forEach(l -> lines.put(l.getFoodLineNo(), l));
        }

        private Stream<String> linesOf(String batchNo) {
            return lines.values().stream().filter(l -> batchNo.equals(l.getBatchNo())).map(FnbOrderLine::getFoodLineNo);
        }

        private List<Item> items(Collection<String> numbers) {
            var result = numbers.stream().map(lines::get).filter(Objects::nonNull)
                    .sorted(Comparator.comparing(FnbOrderLine::getId))
                    .map(l -> new Item(title(l), l.getQty())).toList();
            return result.isEmpty() ? null : result;
        }

        /** 记录里写着的菜与份数。 */
        private List<Item> items(Map<String, BigDecimal> given) {
            return given.entrySet().stream().filter(g -> lines.containsKey(g.getKey()))
                    .map(g -> new Item(title(lines.get(g.getKey())), g.getValue())).toList();
        }

        private String title(FnbOrderLine line) {
            return titles.getOrDefault(line.getBatchNo(), Map.of()).get(line.getSourceLineRef());
        }

        /** 移来的批次原来是哪张预点单；本来就在这张上的为空。 */
        private String origin(FnbOrderBatch batch) {
            return batch == null || checkNo == null || checkNo.equals(batch.getCheckNo()) ? null : batch.getCheckNo();
        }

        private String originTable(FnbOrderBatch batch, Instant at) {
            String from = origin(batch);
            return from == null ? null : tablesAt(from, at);
        }

        private List<FnbTableOccupancy> seats(String check) {
            return seats.computeIfAbsent(check, no -> orders.occupancies().selectList(
                    Wrappers.<FnbTableOccupancy>lambdaQuery()
                            .eq(FnbTableOccupancy::getEntityNo, entity)
                            .eq(FnbTableOccupancy::getCheckNo, no)
                            .orderByAsc(FnbTableOccupancy::getId)));
        }

        /** 那张预点单当时坐的桌；那一刻没有占用（刚放台）就给它坐过的最后一段。 */
        private String tablesAt(String check, Instant at) {
            var stays = seats(check);
            var then = stays.stream().filter(s -> !UtcTime.instant(s.getStartedAt()).isAfter(at)
                    && (s.getEndedAt() == null || UtcTime.instant(s.getEndedAt()).isAfter(at))).toList();
            return code((then.isEmpty() && !stays.isEmpty() ? List.of(stays.getLast()) : then).stream()
                    .map(FnbTableOccupancy::getTableNo).toList());
        }

        private String code(List<String> tableNos) {
            var missing = tableNos.stream().filter(no -> !codes.containsKey(no)).distinct().toList();
            if (!missing.isEmpty()) {
                missing.forEach(no -> codes.put(no, no));
                orders.tables().selectList(Wrappers.<FnbTable>lambdaQuery()
                                .eq(FnbTable::getEntityNo, entity)
                                .eq(FnbTable::getStoreNo, store)
                                .in(FnbTable::getTableNo, missing))
                        .forEach(t -> codes.put(t.getTableNo(), t.getCode() != null ? t.getCode()
                                : Objects.requireNonNullElse(t.getName(), t.getTableNo())));
            }
            return tableNos.isEmpty() ? null
                    : tableNos.stream().distinct().map(codes::get).sorted().collect(Collectors.joining("+"));
        }

        private void receipt(FnbOperationReceipt row, boolean utc, FnbOrderBatch batch, String from, String to) {
            var at = utc ? UtcTime.instant(row.getCreatedAt()) : local(row.getCreatedAt());
            boolean gift = GIFTS.contains(row.getAction());
            String amount = UNPAID.contains(row.getAction()) ? "unpaidMinor" : gift ? "giftMinor"
                    : ManualDiscounts.ACTION.equals(row.getAction()) ? "discountMinor" : null;
            var result = amount == null ? null : tree(row.getResultJson());
            add("OP:" + row.getOperationNo(), row.getAction(), at, kind(row.getOperatorNo()), row.getOperatorNo(),
                    row.getReason(), gift ? items(given(row)) : null,
                    result == null ? null : result.path(amount).asLong(),
                    result == null ? null : text(result.path("currency")),
                    gift && !row.getObjectNo().equals(checkNo) ? row.getObjectNo() : origin(batch),
                    from == null ? originTable(batch, at) : from, to);
        }

        private String kind(String actor) {
            return actor == null ? null : SYSTEM.equals(actor) ? SYSTEM : customers.contains(actor) ? CUSTOMER : STAFF;
        }

        private void add(String no, String action, Instant at, String kind, String actor, String reason,
                List<Item> items, Long amount, String currency, String fromCheck, String from, String to) {
            if (at == null) return;
            rows.put(no, new TableRecordVO(no, action, at, kind, STAFF.equals(kind) ? actor : null, null,
                    blank(reason) ? null : reason, items == null || items.isEmpty() ? null : items, amount,
                    amount == null ? null : currency, fromCheck, from, to));
        }
    }

    /** 有的库把 JSON 列读回成带引号的字符串，再解一层；没有内容给空节点。 */
    private JsonNode tree(String source) {
        if (blank(source)) return json.createObjectNode();
        var node = json.readTree(source);
        return node.isString() ? json.readTree(node.asString()) : node;
    }

    private static String text(JsonNode node) {
        return node.isString() ? node.asString() : null;
    }


    private static Instant local(LocalDateTime at) {
        return at == null ? null : RowTimes.instant(at);
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
