package ai.neargo.shop.food.service.impl;

import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.food.observability.FoodRecoveryLog;
import ai.neargo.shop.food.service.support.DiningChannelSourceStore;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.common.pricing.SourceQuantityUnits;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.event.outbox.PublishOptions;
import ai.neargo.shop.food.dto.DiningPriceFacts;
import ai.neargo.shop.food.dto.KitchenContracts;
import ai.neargo.shop.food.dto.KitchenContracts.FrozenRoutes;
import ai.neargo.shop.food.dto.OrderLineInput;
import ai.neargo.shop.food.dto.ProductionContracts;
import ai.neargo.shop.food.dto.ProductionContracts.ConsumptionVO;
import ai.neargo.shop.food.dto.ProductionContracts.LineVO;
import ai.neargo.shop.food.dto.ProductionContracts.ListQuery;
import ai.neargo.shop.food.dto.RecipePublicationSnapshot;
import ai.neargo.shop.food.entity.FnbKitchenTask;
import ai.neargo.shop.food.entity.FnbKitchenTicket;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.entity.FnbOrderLine;
import ai.neargo.shop.food.entity.FnbKitchenEvent;
import ai.neargo.shop.food.mapper.DishOwnership;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper.ProductionHit;
import ai.neargo.shop.food.mapper.FoodMappers.ConfigRevisionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenTaskMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenTicketMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenEventMapper;
import ai.neargo.shop.food.mapper.FoodProductionEvidenceMapper;
import ai.neargo.shop.food.policy.DiningPriceFactsPolicy;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import ai.neargo.shop.food.policy.ProductionDemandPolicy;
import ai.neargo.shop.food.policy.PublicationDocuments;
import ai.neargo.shop.food.policy.RecipePublicationDocuments;
import ai.neargo.shop.food.service.FoodMaintenanceService.Report;
import ai.neargo.shop.food.service.ProductionConsumptionService;
import ai.neargo.shop.food.service.support.ProductionMarks;
import ai.neargo.shop.food.service.support.ProductionMarks.Mark;
import ai.neargo.shop.food.service.support.ProductionMarks.Reversal;
import ai.neargo.shop.food.service.support.ProductionSourceQuery;
import ai.neargo.shop.food.service.support.ProductionUse;
import ai.neargo.shop.spi.food.DiningServiceEvent;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanFacts;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort;
import ai.neargo.shop.spi.inventory.InventoryProductionFacts;
import ai.neargo.shop.spi.inventory.InventoryProductionPort;
import ai.neargo.shop.spi.inventory.InventoryProductionPort.Command;
import ai.neargo.shop.spi.inventory.InventoryProductionPort.Receipt;
import ai.neargo.shop.spi.user.StoreCardQueryPort;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 出品扣料：库存服务的生产操作是唯一的账，用厨房事件号防重；这里只推算该扣什么、记处理到哪
 * （{@link ProductionMarks}）。漏扣的由恢复作业按厨房事件补。
 */
public class ProductionConsumptionServiceImpl implements ProductionConsumptionService {
    private final FoodRecoveryLog recoveryLog = new FoodRecoveryLog(
            LoggerFactory.getLogger(ProductionConsumptionServiceImpl.class), "food.production.recovery");
    private final OperationReceiptMapper receipts;
    private final ProductionMarks marks;
    private final OrderBatchMapper batches;
    private final OrderLineMapper orderLines;
    private final KitchenTicketMapper tickets;
    private final KitchenTaskMapper tasks;
    private final KitchenEventMapper events;
    private ProductionSourceQuery sources;
    private final ConfigRevisionMapper revisions;
    private final StoreCardQueryPort stores;
    private final InventoryProductionPort inventory;
    private OutboxPublisher outbox;

    @Autowired
    public void setOutbox(@Qualifier("foodOutboxPublisher") OutboxPublisher outbox) {
        this.outbox = outbox;
    }

    private FoodProductionEvidenceMapper evidence;

    @Autowired
    public void setEvidenceMapper(FoodProductionEvidenceMapper evidence) {
        this.evidence = evidence;
    }

    private final ObjectMapper json;
    private final TransactionTemplate tx;
    private final TransactionTemplate read;

    public ProductionConsumptionServiceImpl(
            OperationReceiptMapper receipts,
            OrderBatchMapper batches,
            OrderLineMapper orderLines,
            KitchenTicketMapper tickets,
            KitchenTaskMapper tasks,
            KitchenEventMapper events,
            ConfigRevisionMapper revisions,
            StoreCardQueryPort stores,
            InventoryProductionPort inventory,
            ObjectMapper json,
            PlatformTransactionManager manager) {
        this.receipts = receipts;
        this.marks = new ProductionMarks(receipts, json);
        this.batches = batches;
        this.orderLines = orderLines;
        this.tickets = tickets;
        this.tasks = tasks;
        this.events = events;
        this.sources = new ProductionSourceQuery(events, batches, orderLines, marks);
        this.revisions = revisions;
        this.stores = stores;
        this.json = json;
        this.inventory = inventory;
        tx = new TransactionTemplate(manager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        read = new TransactionTemplate(manager);
        read.setReadOnly(true);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    /** 替换耗料来源查询（测试直接给出拆库后的合并结果）。 */
    public ProductionConsumptionServiceImpl withSourceQuery(ProductionSourceQuery query) {
        this.sources = query;
        return this;
    }

    /** 一次制作的推算、处理标记与它的内容；还没处理过时标记为空。 */
    private record State(ProductionUse use, FnbOperationReceipt row, Mark mark) {}

    @Override
    public ConsumptionVO consume(String entity, String store, String actor, String eventNo) {
        outside();
        scope(entity, store, actor);
        key(eventNo);
        var state = transaction(() -> open(entity, store, actor, eventNo));
        if (state.mark() != null && (ProductionMarks.SETTLED.contains(state.mark().status())
                || "BLOCKED".equals(state.mark().status()))) return view(state, issued(state));
        if (inventory == null) throw unsupported();
        var command = state.use().command();
        var reversal = state.mark() == null ? null : state.mark().reversal();
        try {
            var receipt = reversal == null
                    ? inventory.query(command) : inventory.reverse(reversal.command(command));
            validate(command, receipt);
            boolean loss = reversal != null && "LOSS".equals(reversal.disposition());
            // 扣料的确认不能当成冲回的确认
            if (reversal != null && "CONFIRMED".equals(receipt.status())) throw conflict();
            if ("DISPOSED".equals(receipt.status()) && !loss) throw conflict();
            if (reversal == null && "ABSENT".equals(receipt.status())) {
                receipt = inventory.consume(command);
                validate(command, receipt);
            }
            // 库存服务对 LOSS 冲回回 REVERSED 并另记报损单（d9cb8d9f0），本地按处置记 DISPOSED。
            String status = loss && "REVERSED".equals(receipt.status()) ? "DISPOSED" : receipt.status();
            if (!Set.of("CONFIRMED", "REVERSED", "DISPOSED").contains(status)) status = "UNKNOWN";
            else requireIssued(state.use(), receipt);
            final var result = receipt;
            final String reached = status;
            return view(transaction(() -> mark(state, reached, result.documentNo(), actor)), result);
        } catch (RuntimeException uncertain) {
            try {
                transaction(() -> mark(state, "UNKNOWN", null, actor));
            } catch (RuntimeException unmarked) {
                uncertain.addSuppressed(unmarked);
            }
            throw uncertain;
        }
    }

    /** 推算并读标记；不用扣、推不出的当场记下来，之后不再重算。 */
    private State open(String entity, String store, String actor, String eventNo) {
        var row = marks.find(entity, store, eventNo, false);
        var use = derive(entity, store, eventNo, row == null);
        if (row == null) {
            if ("PREPARED".equals(use.status())) return new State(use, null, null);
            row = marks.add(use, use.status(), null, actor);
        }
        if (!use.requestHash().equals(row.getRequestHash())) throw conflict();
        return new State(use, row, marks.read(row));
    }

    /** 记下库存服务的结果。别的请求已经走得更远（有了结果，或已经在冲回）时，保留它的。 */
    private State mark(State state, String status, String document, String actor) {
        var use = state.use();
        var row = marks.find(use.entityNo(), use.storeNo(), use.eventNo(), true);
        if (row == null) {
            row = marks.add(use, status, document, actor);
        } else {
            var current = marks.read(row);
            boolean reversing = state.mark() != null && state.mark().reversal() != null;
            if (!ProductionMarks.SETTLED.contains(current.status())
                    && reversing == (current.reversal() != null)) {
                marks.change(row, current.to(status, document), actor);
            }
        }
        return new State(use, row, marks.read(row));
    }

    private static void requireIssued(ProductionUse use, Receipt receipt) {
        for (var item : use.items()) {
            var quantity = receipt.issuedLines().stream()
                    .filter(line -> item.itemRef().equals(line.itemRef()))
                    .map(InventoryProductionPort.IssuedLine::quantity)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            if (quantity.compareTo(item.theoryQty()) != 0) throw conflict();
        }
    }

    /** 实扣与成本现问库存服务；问不到时只少这两项，处理状态仍按标记给。 */
    private Receipt issued(State state) {
        var command = state.use().command();
        if (inventory == null || command == null || state.mark() == null
                || !Set.of("CONFIRMED", "REVERSED", "DISPOSED").contains(state.mark().status())) return null;
        try {
            var receipt = inventory.query(command);
            validate(command, receipt);
            return Set.of("CONFIRMED", "REVERSED", "DISPOSED").contains(receipt.status()) ? receipt : null;
        } catch (RuntimeException unavailable) {
            recoveryLog.failed(state.use().eventNo(), unavailable);
            return null;
        }
    }

    @Override
    public ConsumptionVO adjust(
            String entity,
            String store,
            String actor,
            String taskNo,
            ProductionContracts.AdjustmentReq req,
            String key) {
        outside();
        scope(entity, store, actor);
        key(taskNo);
        if (key == null
                || key.isBlank()
                || key.length() > 128
                || req == null
                || req.version() == null
                || req.version() < 0
                || req.version() == Long.MAX_VALUE
                || req.kind() == null
                || !Set.of("MATERIAL_SUPPLEMENT", "MATERIAL_WASTE").contains(req.kind())
                || req.reason() == null
                || req.reason().isBlank()
                || req.reason().length() > 255) throw BizException.of(ErrorCode.BAD_REQUEST);
        try {
            InventoryDemandPlanFacts.quantity(req.qty(), false);
        } catch (IllegalArgumentException invalid) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        String operation =
                FoodCommandFingerprint.hash("production-adjust-key:v1", entity, store, key);
        String hash =
                FoodCommandFingerprint.hash(
                        "production-adjust:v1", actor, taskNo, json.writeValueAsString(req));
        var event =
                transaction(
                        () -> {
                            var task =
                                    tasks.selectOne(
                                            Wrappers.<FnbKitchenTask>lambdaQuery()
                                                    .eq(FnbKitchenTask::getEntityNo, entity)
                                                    .eq(FnbKitchenTask::getTaskNo, taskNo));
                            if (task == null) throw missing();
                            var ticket =
                                    tickets.selectOne(
                                            Wrappers.<FnbKitchenTicket>lambdaQuery()
                                                    .eq(FnbKitchenTicket::getEntityNo, entity)
                                                    .eq(
                                                            FnbKitchenTicket::getTicketNo,
                                                            task.getTicketNo()));
                            if (ticket == null) throw missing();
                            var batch =
                                    batches.selectOne(
                                            Wrappers.<FnbOrderBatch>lambdaQuery()
                                                    .eq(FnbOrderBatch::getEntityNo, entity)
                                                    .eq(FnbOrderBatch::getStoreNo, store)
                                                    .eq(
                                                            FnbOrderBatch::getBatchNo,
                                                            ticket.getBatchNo())
                                                    .last("FOR UPDATE"));
                            if (batch == null) throw missing();
                            var prior =
                                    events.selectOne(
                                            Wrappers.<FnbKitchenEvent>lambdaQuery()
                                                    .eq(FnbKitchenEvent::getEntityNo, entity)
                                                    .eq(
                                                            FnbKitchenEvent::getOperationKey,
                                                            operation));
                            if (prior != null) {
                                if (!hash.equals(prior.getSourceRequestHash())) throw conflict();
                                return prior;
                            }
                            task =
                                    tasks.selectOne(
                                            Wrappers.<FnbKitchenTask>lambdaQuery()
                                                    .eq(FnbKitchenTask::getEntityNo, entity)
                                                    .eq(FnbKitchenTask::getTaskNo, taskNo)
                                                    .last("FOR UPDATE"));
                            if (!"ACCEPTED".equals(batch.getStatus())
                                    || !"MAKE".equals(task.getTaskRole())
                                    || !req.version().equals(task.getVersion())
                                    || req.qty().compareTo(task.getQty()) > 0) throw conflict();
                            var created = new FnbKitchenEvent();
                            created.setEntityNo(entity);
                            created.setEventNo(BizKey.next("FSEV"));
                            created.setTaskNo(taskNo);
                            created.setAction(req.kind());
                            created.setQty(req.qty());
                            created.setOperationKey(operation);
                            created.setSourceRequestHash(hash);
                            created.setReason(req.reason());
                            created.setCreatedBy(actor);
                            created.setUpdatedBy(actor);
                            created.setCreatedAt(UtcTime.now());
                            created.setUpdatedAt(created.getCreatedAt());
                            created.setVersion(0L);
                            events.insert(created);
                            task.setUpdatedBy(actor);
                            task.setUpdatedAt(created.getCreatedAt());
                            if (tasks.updateById(task) != 1) throw conflict();
                            if (outbox == null) throw unsupported();
                            outbox.publish(
                                    new DiningServiceEvent(
                                            created.getEventNo(),
                                            entity,
                                            store,
                                            batch.getBatchNo(),
                                            ticket.getTicketNo(),
                                            taskNo,
                                            task.getFoodLineNo(),
                                            task.getComponentNo(),
                                            task.getStationNo(),
                                            task.getTaskRole(),
                                            task.getRouteVersion(),
                                            req.kind(),
                                            req.qty(),
                                            req.reason(),
                                            actor,
                                            created.getCreatedAt().toInstant(ZoneOffset.UTC)),
                                    new PublishOptions("FOOD_KITCHEN_TASK:" + taskNo, 1));
                            return created;
                        });
        return consume(entity, store, actor, event.getEventNo());
    }

    @Override
    public ConsumptionVO reverse(
            String entity,
            String store,
            String actor,
            String event,
            ProductionContracts.ReverseReq req,
            String key) {
        outside();
        scope(entity, store, actor);
        key(event);
        if (key == null
                || key.isBlank()
                || key.length() > 128
                || req == null
                || req.version() == null
                || req.version() < 0
                || req.reason() == null
                || req.reason().isBlank()
                || req.reason().length() > 255) throw BizException.of(ErrorCode.BAD_REQUEST);
        if(req.disposition()!=null && (!Set.of("RESALE","LOSS").contains(req.disposition())
                ||req.reasonCode()==null||req.reasonCode().isBlank()||req.reasonCode().length()>32))throw BizException.of(ErrorCode.BAD_REQUEST);
        if(req.disposition()==null&&req.reasonCode()!=null)throw BizException.of(ErrorCode.BAD_REQUEST);
        var originalCommand = transaction(() -> {
            if (marks.find(entity, store, event, false) == null) throw missing();
            return derive(entity, store, event, false).command();
        });
        if (originalCommand == null) throw conflict();
        // 在餐饮锁外先核对处置参数，再落冲回意图。
        if(inventory instanceof ai.neargo.shop.food.port.FoodProductionInventoryRouter router)
            router.validateDisposition(originalCommand,req.disposition(),req.reasonCode(),actor);
        else if(req.disposition()!=null)throw unsupported();
        String hash =
                FoodCommandFingerprint.hash(
                        "production-reverse:v1",
                        entity,
                        store,
                        actor,
                        event,
                        key,
                        json.writeValueAsString(req));
        transaction(
                () -> {
                    var row = marks.find(entity, store, event, true);
                    var current = marks.read(row);
                    if (current.reversal() != null) {
                        if (!hash.equals(current.reversal().hash())) throw conflict();
                        return null;
                    }
                    if (!"CONFIRMED".equals(current.status())
                            || !req.version().equals(row.getVersion())) throw conflict();
                    marks.change(row, current.reversing(new Reversal(BizKey.next("FRVS"), req.reason(),
                            req.disposition(), req.reasonCode(), req.disposition() == null ? null : actor, hash)),
                            actor);
                    return null;
                });
        return consume(entity, store, actor, event);
    }

    @Override
    public Report recover(int limit) {
        outside();
        if (limit < 1 || limit > 200) throw BizException.of(ErrorCode.BAD_REQUEST);
        // Reserve part of the same budget for the commit-to-first-prepare crash gap.
        var missed = DataScopeContext.executeWithoutScope(() -> sources.unconsumed(Math.max(1, limit / 2)));
        int pendingBudget = limit - missed.size();
        var pending = pendingBudget == 0 ? List.<FnbOperationReceipt>of()
                : DataScopeContext.executeWithoutScope(() -> marks.unfinished(pendingBudget));
        int completed = 0;
        for (var row : pending) {
            if (recoverEvent(row.getEntityNo(), row.getStoreNo(), row.getObjectNo())) completed++;
        }
        for (var source : missed) {
            if (recoverEvent(source.entityNo(), source.storeNo(), source.eventNo())) completed++;
        }
        return new Report(completed, pending.size() + missed.size() - completed);
    }

    private boolean recoverEvent(String entity, String store, String eventNo) {
        ConsumptionVO result;
        try {
            result = consume(entity, store, "SYSTEM", eventNo);
        } catch (RuntimeException unresolved) {
            recoveryLog.failed(eventNo, unresolved);
            return false;
        }
        if (result.consumptionPending()) {
            recoveryLog.pending(eventNo, result.status());
            return false;
        }
        recoveryLog.resolved(eventNo);
        return true;
    }

    @Override
    public PageData<ConsumptionVO> list(
            String entity, String store, String actor, ListQuery query) {
        outside();
        scope(entity, store, actor);
        if (query == null
                || query.from() == null
                || query.to() == null
                || !query.from().isBefore(query.to())
                || query.from().getYear() < 1000
                || query.to().getYear() > 9999
                || ChronoUnit.DAYS.between(query.from(), query.to()) > 93)
            throw BizException.of(ErrorCode.BAD_REQUEST);
        int page = query.page() == null ? 1 : query.page();
        int size = query.size() == null ? 20 : query.size();
        if (page < 1
                || size < 1
                || size > 100
                || invalidFilter(query.skuNo(), 32)
                || invalidFilter(query.itemRef(), 64)
                || query.status() != null
                        && !Set.of(
                                        "PREPARED",
                                        "SUBMITTED",
                                        "UNKNOWN",
                                        "CONFIRMED",
                                        "FAILED",
                                        "BLOCKED",
                                        "REVERSED",
                                        "DISPOSED",
                                        "NOT_REQUIRED",
                                        "REVERSAL_PENDING")
                                .contains(query.status()))
            throw BizException.of(ErrorCode.BAD_REQUEST);
        return DataScopeContext.executeWithoutScope(() ->
                read.execute(status -> productionPage(entity, store, query, page, size)));
    }

    /** 在同一快照中先合并窄键，再精确计数、分页。不同出品单的事件时间可以交错。 */
    private PageData<ConsumptionVO> productionPage(String entity, String store, ListQuery query, int page, int size) {
        Set<String> lines = query.skuNo() == null ? null : sources.skuLines(entity, store, query);
        if (lines != null && lines.isEmpty()) return PageData.of(List.of(), 0, page, size);
        var numbers = receipts.productionTickets(entity, store, query);
        var hits = DishOwnership.collect(numbers, group -> receipts.productionHits(entity, store, query, group));
        if (lines != null) hits.removeIf(hit -> !lines.contains(hit.foodLineNo()));
        hits.sort(Comparator.comparing(ProductionHit::eventTime, Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparingLong(ProductionHit::receiptId).reversed());
        var ids = hits.stream().skip(((long) page - 1) * size).limit(size).map(ProductionHit::receiptId).toList();
        if (ids.isEmpty()) return PageData.of(List.of(), hits.size(), page, size);
        return PageData.of(projected(entity, store, ids), hits.size(), page, size);
    }

    @Override
    public List<ai.neargo.shop.food.dto.ProductionContracts.PendingVO> pending(
            String entity, String store, String actor,
            ai.neargo.shop.food.dto.ProductionContracts.PendingQuery query) {
        outside();
        scope(entity, store, actor);
        return DataScopeContext.executeWithoutScope(
                () -> sources.pending(entity, store, query.afterId(), query.limit()));
    }

    private boolean invalidFilter(String value, int max) {
        return value != null
                && (value.isBlank() || value.length() > max || !value.equals(value.trim()));
    }

    @Override
    public ConsumptionVO get(String entity, String store, String actor, String eventNo) {
        outside();
        scope(entity, store, actor);
        key(eventNo);
        var state = transaction(() -> {
            if (marks.find(entity, store, eventNo, false) == null) throw missing();
            return open(entity, store, actor, eventNo);
        });
        return view(state, issued(state));
    }

    /** 列表按页批量读取，不为每一条回执重新走事件、任务、出品单、批次、菜和历史开做量。 */
    private List<ConsumptionVO> projected(String entity, String store, List<Long> ids) {
        var rows = index(receipts.selectList(Wrappers.<FnbOperationReceipt>lambdaQuery()
                .eq(FnbOperationReceipt::getEntityNo, entity).eq(FnbOperationReceipt::getStoreNo, store)
                .in(FnbOperationReceipt::getId, ids)), FnbOperationReceipt::getId);
        var byEvent = index(events.selectList(Wrappers.<FnbKitchenEvent>lambdaQuery()
                .eq(FnbKitchenEvent::getEntityNo, entity)
                .in(FnbKitchenEvent::getEventNo,
                        rows.values().stream().map(FnbOperationReceipt::getObjectNo).toList())),
                FnbKitchenEvent::getEventNo);
        var byTask = index(tasks.selectList(Wrappers.<FnbKitchenTask>lambdaQuery()
                .eq(FnbKitchenTask::getEntityNo, entity)
                .in(FnbKitchenTask::getTaskNo, byEvent.values().stream().map(FnbKitchenEvent::getTaskNo).toList())),
                FnbKitchenTask::getTaskNo);
        var byTicket = index(tickets.selectList(Wrappers.<FnbKitchenTicket>lambdaQuery()
                .eq(FnbKitchenTicket::getEntityNo, entity)
                .in(FnbKitchenTicket::getTicketNo, byTask.values().stream().map(FnbKitchenTask::getTicketNo).toList())),
                FnbKitchenTicket::getTicketNo);
        var byBatch = index(batches.selectList(Wrappers.<FnbOrderBatch>lambdaQuery()
                .eq(FnbOrderBatch::getEntityNo, entity).eq(FnbOrderBatch::getStoreNo, store)
                .in(FnbOrderBatch::getBatchNo, byTicket.values().stream().map(FnbKitchenTicket::getBatchNo).toList())),
                FnbOrderBatch::getBatchNo);
        var byLine = index(orderLines.selectList(Wrappers.<FnbOrderLine>lambdaQuery()
                .eq(FnbOrderLine::getEntityNo, entity).in(FnbOrderLine::getBatchNo, byBatch.keySet())
                .in(FnbOrderLine::getFoodLineNo, byTask.values().stream().map(FnbKitchenTask::getFoodLineNo).toList())),
                FnbOrderLine::getFoodLineNo);
        var components = byTask.values().stream().map(FnbKitchenTask::getComponentNo)
                .filter(Objects::nonNull).distinct().toList();
        Map<String, FoodProductionEvidenceMapper.Reference> refs = components.isEmpty() || evidence == null
                ? Map.of() : evidence.componentReferences(entity, components).stream()
                .collect(Collectors.toMap(FoodProductionEvidenceMapper.Reference::componentNo, Function.identity()));
        var before = previousStarts(entity, byTask.keySet());
        var result = new ArrayList<ConsumptionVO>();
        for (Long id : ids) {
            var row = required(rows, id);
            var event = required(byEvent, row.getObjectNo());
            var task = required(byTask, event.getTaskNo());
            var ticket = required(byTicket, task.getTicketNo());
            var batch = required(byBatch, ticket.getBatchNo());
            var line = required(byLine, task.getFoodLineNo());
            if (!batch.getBatchNo().equals(line.getBatchNo())) throw missing();
            var use = derive(entity, store, event.getEventNo(), false, event, task, ticket, batch, line,
                    before, refs);
            result.add(view(new State(use, row, marks.read(row)), null));
        }
        return result;
    }

    private static <K, T> Map<K, T> index(List<T> rows, Function<T, K> key) {
        if (rows.isEmpty()) throw missing();
        return rows.stream().collect(Collectors.toMap(key, Function.identity()));
    }

    private static <K, T> T required(Map<K, T> rows, K key) {
        var row = rows.get(key);
        if (row == null) throw missing();
        return row;
    }

    private Map<String, BigDecimal> previousStarts(String entity, Set<String> tasks) {
        var totals = new HashMap<String, BigDecimal>();
        var before = new HashMap<String, BigDecimal>();
        for (var event : events.selectList(Wrappers.<FnbKitchenEvent>lambdaQuery()
                .select(FnbKitchenEvent::getTaskNo, FnbKitchenEvent::getEventNo, FnbKitchenEvent::getQty)
                .eq(FnbKitchenEvent::getEntityNo, entity).in(FnbKitchenEvent::getTaskNo, tasks)
                .eq(FnbKitchenEvent::getAction, "START").orderByAsc(FnbKitchenEvent::getId))) {
            before.put(event.getEventNo(), totals.getOrDefault(event.getTaskNo(), BigDecimal.ZERO));
            totals.merge(event.getTaskNo(), event.getQty(), BigDecimal::add);
        }
        return before;
    }

    /**
     * 由厨房事件与批次冻结内容推出这次该扣什么。
     *
     * @param first 第一次处理：批次必须已接单、数量对得上；处理过的事件，批次后来怎么变都不影响推算
     */
    private ProductionUse derive(String entity, String store, String eventNo, boolean first) {
        var event =
                events.selectOne(
                        Wrappers.<FnbKitchenEvent>lambdaQuery()
                                .eq(FnbKitchenEvent::getEntityNo, entity)
                                .eq(FnbKitchenEvent::getEventNo, eventNo));
        if (event == null) throw missing();
        var task =
                tasks.selectOne(
                        Wrappers.<FnbKitchenTask>lambdaQuery()
                                .eq(FnbKitchenTask::getEntityNo, entity)
                                .eq(FnbKitchenTask::getTaskNo, event.getTaskNo()));
        if (task == null) throw missing();
        var ticket =
                tickets.selectOne(
                        Wrappers.<FnbKitchenTicket>lambdaQuery()
                                .eq(FnbKitchenTicket::getEntityNo, entity)
                                .eq(FnbKitchenTicket::getTicketNo, task.getTicketNo()));
        if (ticket == null) throw missing();
        var batch =
                batches.selectOne(
                        Wrappers.<FnbOrderBatch>lambdaQuery()
                                .eq(FnbOrderBatch::getEntityNo, entity)
                                .eq(FnbOrderBatch::getStoreNo, store)
                                .eq(FnbOrderBatch::getBatchNo, ticket.getBatchNo()));
        if (batch == null) throw missing();
        var line =
                orderLines.selectOne(
                        Wrappers.<FnbOrderLine>lambdaQuery()
                                .eq(FnbOrderLine::getEntityNo, entity)
                                .eq(FnbOrderLine::getFoodLineNo, task.getFoodLineNo())
                                .eq(FnbOrderLine::getBatchNo, batch.getBatchNo()));
        if (line == null) throw missing();
        return derive(entity, store, eventNo, first, event, task, ticket, batch, line, null, null);
    }

    private ProductionUse derive(String entity, String store, String eventNo, boolean first, FnbKitchenEvent event,
            FnbKitchenTask task, FnbKitchenTicket ticket, FnbOrderBatch batch, FnbOrderLine line,
            Map<String, BigDecimal> started, Map<String, FoodProductionEvidenceMapper.Reference> refs) {
        if (!Set.of("START", "MATERIAL_SUPPLEMENT", "MATERIAL_WASTE").contains(event.getAction())
                || !"MAKE".equals(task.getTaskRole())
                || first && !"ACCEPTED".equals(batch.getStatus())
                || event.getCreatedAt() == null
                || event.getQty() == null
                || event.getQty().signum() <= 0
                || first && event.getQty().compareTo(task.getQty()) > 0) throw unsupported();
        var frozen = json.readTree(batch.getFrozenRequest());
        var source = plannedSource(batch, line, frozen, entity, store);
        var routes = json.treeToValue(frozen.get("kitchenRoutes"), FrozenRoutes.class);
        if (routes == null
                || routes.routes().stream()
                        .noneMatch(
                                r ->
                                        task.getStationNo().equals(r.stationNo())
                                                && "MAKE".equals(r.taskRole())
                                                && task.getRouteVersion() == r.routeVersion()))
            throw conflict();
        var planNode = frozen.get("inventoryPlan");
        if (planNode == null || planNode.isNull())
            // 下单时有配方的菜一定有清单；没有，说明点的菜都不用扣原料
            return SELF_PLANNED.contains(String.valueOf(batch.getPayMode())) ? untracked(batch, ticket, event)
                    : deriveLegacy(entity, store, eventNo, event, task, ticket, batch, line, frozen);
        var plan = json.treeToValue(planNode, InventoryDemandPlanPort.Plan.class);
        try {
            InventoryDemandPlanFacts.validate(plan);
        } catch (IllegalArgumentException invalid) {
            throw conflict();
        }
        if (!entity.equals(plan.scope().entityNo())) throw conflict();
        String componentRef;
        if (task.getComponentNo() != null) {
            if (evidence == null) throw unsupported();
            if (refs == null) {
                componentRef = evidence.componentReference(entity, line.getFoodLineNo(), task.getComponentNo());
            } else {
                var ref = refs.get(task.getComponentNo());
                componentRef = ref != null && line.getFoodLineNo().equals(ref.foodLineNo())
                        ? ref.sourceComponentRef() : null;
            }
        } else {
            var units = source.units().stream().filter(unit -> "MAIN".equals(unit.kind())).toList();
            if (units.size() != 1) throw conflict();
            componentRef = units.getFirst().componentRef();
        }
        final String sourceComponent = componentRef;
        var branches =
                plan.branches().stream()
                        .filter(
                                b ->
                                        sourceComponent != null
                                                && sourceComponent.equals(b.sourceComponentRef())
                                                && store.equals(b.storeNo()))
                        .toList();
        if (branches.isEmpty() && sourceComponent != null
                && SELF_PLANNED.contains(String.valueOf(batch.getPayMode())))
            return untracked(batch, ticket, event);
        if (branches.size() != 1) throw conflict();
        var branch = branches.getFirst();
        var sourceUnits =
                source.units().stream()
                        .filter(unit -> sourceComponent.equals(unit.componentRef()))
                        .toList();
        if (sourceUnits.size() != 1) throw conflict();
        var makers =
                routes.routes().stream()
                        .filter(
                                route ->
                                        "MAKE".equals(route.taskRole())
                                                && sourceUnits
                                                        .getFirst()
                                                        .skuNo()
                                                        .equals(route.skuNo()))
                        .sorted(Comparator.comparing(KitchenContracts.FrozenRoute::stationNo))
                        .toList();
        if (makers.isEmpty()) throw conflict();
        boolean required =
                branch.leaves().stream()
                                .anyMatch(
                                        leaf ->
                                                "RECIPE_MATERIAL"
                                                        .equals(
                                                                InventoryDemandPlanFacts.sourceKind(
                                                                        branch, leaf)))
                        && makers.getFirst().stationNo().equals(task.getStationNo());
        // 补料、报废各算各的，不和开做累计
        var before = BigDecimal.ZERO;
        if (required && "START".equals(event.getAction())) {
            before = started == null ? startedBefore(event) : required(started, eventNo);
        }
        var sourceLeaves = new ArrayList<InventoryProductionPort.SourceLeaf>();
        var materialQty = new TreeMap<String, BigDecimal>();
        var materialDefinitions = new HashMap<String, InventoryDemandPlanPort.Leaf>();
        if (required)
            for (var leaf : branch.leaves()) {
                if (!"RECIPE_MATERIAL".equals(InventoryDemandPlanFacts.sourceKind(branch, leaf)))
                    continue;
                // 整行用料是一次算出、向上取整的，分次开做按比例反算常常除不尽。
                // 改按累计份数求应扣量，这次只扣与前面的差额：各次相加正好等于计划量。
                var quantity = share(leaf.quantity(), before.add(event.getQty()), branch.quantity())
                        .subtract(share(leaf.quantity(), before, branch.quantity()))
                        .stripTrailingZeros();
                if (quantity.signum() == 0) continue; // 前面进位时已经扣过
                InventoryDemandPlanFacts.quantity(quantity, false);
                sourceLeaves.add(new InventoryProductionPort.SourceLeaf(leaf.leafRef(), quantity));
                materialQty.merge(leaf.itemRef(), quantity, BigDecimal::add);
                var previous = materialDefinitions.putIfAbsent(leaf.itemRef(), leaf);
                if (previous != null
                        && (!previous.unit().equals(leaf.unit())
                                || !previous.definitionHash().equals(leaf.definitionHash())))
                    throw conflict();
            }
        var demand =
                materialQty.entrySet().stream()
                        .map(
                                e ->
                                        new InventoryProductionPort.Line(
                                                e.getKey(),
                                                e.getValue(),
                                                materialDefinitions.get(e.getKey()).unit(),
                                                materialDefinitions
                                                        .get(e.getKey())
                                                        .definitionHash()))
                        .toList();
        String purpose =
                "START".equals(event.getAction())
                        ? ("REMAKE".equals(ticket.getKind()) ? "REMAKE" : "PRODUCTION")
                        : event.getAction();
        boolean consumes = !demand.isEmpty();
        var command =
                consumes
                        ? new Command(
                                entity,
                                store,
                                eventNo,
                                purpose,
                                event.getCreatedAt().toInstant(ZoneOffset.UTC),
                                demand,
                                new InventoryProductionPort.PlanProof(
                                        plan.scope(),
                                        plan.planHash(),
                                        sourceComponent,
                                        sourceLeaves))
                        : null;
        var items = new ArrayList<ProductionUse.Item>();
        for (var material : demand)
            items.add(new ProductionUse.Item(items.size() + 1, sourceComponent, material.itemRef(),
                    material.quantity(), material.unit(), branch.recipeRevisionNo()));
        return new ProductionUse(entity, store, eventNo, purpose, consumes ? "PREPARED" : "NOT_REQUIRED",
                command == null ? plan.planHash() : fingerprint(command), command, null,
                batch.getBusinessDate(), event.getCreatedAt(), items);
    }

    /** 同一个任务在这次之前已经开做的份数；只看更早的事件，重放时结果不变。 */
    private BigDecimal startedBefore(FnbKitchenEvent event) {
        return events.selectList(Wrappers.<FnbKitchenEvent>lambdaQuery()
                        .eq(FnbKitchenEvent::getEntityNo, event.getEntityNo())
                        .eq(FnbKitchenEvent::getTaskNo, event.getTaskNo())
                        .eq(FnbKitchenEvent::getAction, "START")
                        .lt(FnbKitchenEvent::getId, event.getId()))
                .stream().map(FnbKitchenEvent::getQty).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** 做这么多份该用多少料，向上取整到库存精度；份数等于计划份数时就是计划量。 */
    private static BigDecimal share(BigDecimal planned, BigDecimal servings, BigDecimal planServings) {
        return planned.multiply(servings).divide(planServings, 6, RoundingMode.UP);
    }

    /** 用料清单由餐饮自己算的单，里面不含不记库存的菜；外卖平台的清单要齐全，少一道就是错 */
    private static final Set<String> SELF_PLANNED = Set.of("PREPAY", "POSTPAY");

    /** 不用原料的菜：不在用料清单里，开工不扣料 */
    private static ProductionUse untracked(FnbOrderBatch batch, FnbKitchenTicket ticket, FnbKitchenEvent event) {
        String purpose = !"START".equals(event.getAction()) ? event.getAction()
                : "REMAKE".equals(ticket.getKind()) ? "REMAKE" : "PRODUCTION";
        return new ProductionUse(batch.getEntityNo(), batch.getStoreNo(), event.getEventNo(), purpose, "NOT_REQUIRED",
                PricingSnapshotHash.of(List.of("FOOD_UNTRACKED_STOCK_V1", event.getEventNo())), null, null,
                batch.getBusinessDate(), event.getCreatedAt(), List.of());
    }

    /**
     * Immutable orders predating demand-plan authority retain their original theoretical
     * projection.
     */
    private record ProductionUnit(String componentRef, String kind, String skuNo) {}

    private record ProductionSource(List<ProductionUnit> units) {}

    /**
     * Native channel composition is its own immutable source; it never masquerades as an ordinary
     * price quote.
     */
    private ProductionSource plannedSource(
            FnbOrderBatch batch, FnbOrderLine line, JsonNode frozen, String entity, String store) {
        if ("CHANNEL".equals(batch.getPayMode())) {
            var source = json.treeToValue(frozen, DiningChannelSourceStore.FrozenSource.class);
            if (source.schema() != 1
                    || !Objects.equals(source.sourceHash(), batch.getQuoteHash())
                    || source.cartLines().size() != source.original().lines().size())
                throw conflict();
            int index = -1;
            for (int i = 0; i < source.cartLines().size(); i++) {
                if (line.getSourceLineRef().equals(source.cartLines().get(i).sourceLineRef())) {
                    if (index >= 0) throw conflict();
                    index = i;
                }
            }
            if (index < 0) throw conflict();
            var input = source.cartLines().get(index);
            var original = source.original().lines().get(index);
            var main =
                    original.components().stream()
                            .filter(component -> "MAIN".equals(component.externalKind()))
                            .toList();
            if (main.size() != 1
                    || !line.getSkuNo().equals(input.skuNo())
                    || !line.getGoodsNo().equals(input.goodsNo())
                    || line.getQty().compareTo(input.qty()) != 0
                    || !line.getSkuNo().equals(original.skuNo())
                    || !line.getGoodsNo().equals(original.goodsNo())
                    || line.getQty().compareTo(original.quantity()) != 0
                    || !line.getUnit().equals(main.getFirst().unit())) throw conflict();
            return new ProductionSource(
                    original.components().stream()
                            .map(
                                    component ->
                                            new ProductionUnit(
                                                    PricingSnapshotHash.of(
                                                            List.of(
                                                                    source.sourceNo(),
                                                                    input.sourceLineRef(),
                                                                    component.logicalKey())),
                                                    component.externalKind(),
                                                    component.skuNo()))
                            .toList());
        }
        var facts = json.treeToValue(frozen.get("facts"), DiningPriceFacts.class);
        if (facts == null || facts.payload() == null || facts.payload().cart() == null)
            throw conflict();
        var cart = facts.payload().cart();
        DiningPriceFactsPolicy.validate(
                facts, entity, store, cart.cartNo(), cart.version(), facts.payload().subjectNo());
        var choices =
                cart.lines().stream()
                        .filter(c -> line.getSourceLineRef().equals(c.sourceLineRef()))
                        .toList();
        if (choices.size() != 1) throw conflict();
        var choice = choices.getFirst();
        if (!line.getSkuNo().equals(choice.skuNo())
                || !line.getGoodsNo().equals(choice.goodsNo())
                || choice.qty().compareTo(line.getQty()) != 0) throw conflict();
        var selectedItems =
                facts.payload().composition().items().stream()
                        .filter(
                                i ->
                                        choice.menuNo().equals(i.menuNo())
                                                && choice.menuItemNo().equals(i.menuItemNo())
                                                && choice.goodsNo().equals(i.goodsNo()))
                        .toList();
        if (selectedItems.size() != 1
                || selectedItems.getFirst().dish() == null
                || selectedItems.getFirst().dish().measurement() == null
                || !SourceQuantityUnits.same(
                        line.getUnit(), selectedItems.getFirst().dish().measurement().unit()))
            throw conflict();
        return new ProductionSource(
                facts.payload().units().stream()
                        .filter(unit -> choice.sourceLineRef().equals(unit.sourceLineNo()))
                        .map(
                                unit ->
                                        new ProductionUnit(
                                                unit.componentRef(), unit.kind(), unit.skuNo()))
                        .toList());
    }

    private ProductionUse deriveLegacy(String entity, String store, String eventNo, FnbKitchenEvent event,
            FnbKitchenTask task, FnbKitchenTicket ticket, FnbOrderBatch batch, FnbOrderLine line, JsonNode frozen) {
        if (!"START".equals(event.getAction())) throw unsupported();
        var facts = json.treeToValue(frozen.get("facts"), DiningPriceFacts.class);
        if (facts == null || facts.payload() == null || facts.payload().cart() == null)
            throw conflict();
        var cart = facts.payload().cart();
        DiningPriceFactsPolicy.validate(
                facts, entity, store, cart.cartNo(), cart.version(), facts.payload().subjectNo());
        var choices =
                cart.lines().stream()
                        .filter(c -> line.getSourceLineRef().equals(c.sourceLineRef()))
                        .toList();
        if (choices.size() != 1) throw conflict();
        var choice = choices.getFirst();
        if (!line.getSkuNo().equals(choice.skuNo())
                || !line.getGoodsNo().equals(choice.goodsNo())
                || choice.qty().compareTo(line.getQty()) != 0) throw conflict();
        var selectedItems =
                facts.payload().composition().items().stream()
                        .filter(
                                i ->
                                        choice.menuNo().equals(i.menuNo())
                                                && choice.menuItemNo().equals(i.menuItemNo())
                                                && choice.goodsNo().equals(i.goodsNo()))
                        .toList();
        if (selectedItems.size() != 1
                || selectedItems.getFirst().dish() == null
                || selectedItems.getFirst().dish().measurement() == null
                || !SourceQuantityUnits.same(
                        line.getUnit(), selectedItems.getFirst().dish().measurement().unit()))
            throw conflict();
        var routes = json.treeToValue(frozen.get("kitchenRoutes"), FrozenRoutes.class);
        if (routes == null
                || routes.routes().stream()
                        .noneMatch(
                                r ->
                                        task.getStationNo().equals(r.stationNo())
                                                && "MAKE".equals(r.taskRole())
                                                && task.getRouteVersion() == r.routeVersion()))
            throw conflict();
        String blocked = "FINISHED_SKU_STOCK_PLAN";
        Recipe recipe = null;
        List<InventoryProductionPort.Line> demand = List.of();
        if (task.getComponentNo() != null) blocked = "COMPONENT_DEMAND_UNSUPPORTED";
        else if (!SourceQuantityUnits.same("EA", line.getUnit())) blocked = "SALE_UNIT_UNSUPPORTED";
        else if (facts.payload().units().stream()
                .anyMatch(
                        u ->
                                choice.sourceLineRef().equals(u.sourceLineNo())
                                        && !"MAIN".equals(u.kind())))
            blocked = "COMPOSITE_DEMAND_UNSUPPORTED";
        else {
            var makers =
                    routes.routes().stream()
                            .filter(
                                    r ->
                                            choice.skuNo().equals(r.skuNo())
                                                    && "MAKE".equals(r.taskRole()))
                            .toList();
            if (makers.isEmpty()
                    || makers.stream()
                            .noneMatch(
                                    r ->
                                            r.stationNo().equals(task.getStationNo())
                                                    && r.routeVersion() == task.getRouteVersion()))
                throw conflict();
            if (makers.size() != 1) blocked = "MULTIPLE_MAKE_ROUTES";
            else {
                recipe = recipe(entity, store, facts, choice);
                if (recipe == null) blocked = "FROZEN_RECIPE_MISSING";
                else {
                    try {
                        demand =
                                ProductionDemandPolicy.evaluate(
                                        recipe.body(), choice, event.getQty());
                    } catch (BizException unavailable) {
                        if (unavailable.errorCode() == ErrorCode.ENTITLEMENT_FEATURE_UNAVAILABLE)
                            blocked = "FROZEN_RECIPE_DEMAND_UNSUPPORTED";
                        else if (unavailable.errorCode() == ErrorCode.CONFLICT)
                            blocked = "FROZEN_RECIPE_ADJUSTMENT_CONFLICT";
                        else throw unavailable;
                    }
                }
            }
        }
        String purpose = "REMAKE".equals(ticket.getKind()) ? "REMAKE" : "PRODUCTION";
        var command =
                demand.isEmpty()
                        ? null
                        : new Command(
                                entity,
                                store,
                                eventNo,
                                purpose,
                                event.getCreatedAt().toInstant(ZoneOffset.UTC),
                                demand);
        // Schema two is a local blocked projection, never an inventory posting command or receipt.
        // The original event/source identity and explicit reason remain queryable even without
        // theory lines.
        var snapshot =
                new BlockedProjection(
                        2,
                        blocked,
                        entity,
                        store,
                        eventNo,
                        task.getTaskNo(),
                        ticket.getTicketNo(),
                        line.getFoodLineNo(),
                        task.getComponentNo(),
                        facts.sourceHash(),
                        command);
        var items = new ArrayList<ProductionUse.Item>();
        for (var material : demand)
            items.add(new ProductionUse.Item(items.size() + 1,
                    task.getTaskNo() + "/" + choice.sourceLineRef() + "/" + material.itemRef(), material.itemRef(),
                    material.quantity(), material.unit(), recipe.revisionNo()));
        return new ProductionUse(entity, store, eventNo, purpose, "BLOCKED",
                command == null ? PricingSnapshotHash.of(snapshot) : fingerprint(command), null, blocked,
                batch.getBusinessDate(), event.getCreatedAt(), items);
    }

    private record BlockedProjection(
            int schema,
            String blockReason,
            String entityNo,
            String storeNo,
            String sourceEventNo,
            String taskNo,
            String ticketNo,
            String foodLineNo,
            String componentNo,
            String frozenSourceHash,
            Command theory) {}

    private record Recipe(String revisionNo, RecipePublicationSnapshot body) {}

    private Recipe recipe(
            String entity, String store, DiningPriceFacts facts, OrderLineInput choice) {
        var menus =
                facts.payload().menus().stream()
                        .filter(
                                m ->
                                        choice.menuNo().equals(m.menuNo())
                                                && choice.menuRevisionNo().equals(m.revisionNo()))
                        .toList();
        if (menus.size() != 1 || facts.payload().composition() == null) throw conflict();
        var catalog =
                facts.payload().composition().items().stream()
                        .filter(
                                i ->
                                        choice.menuNo().equals(i.menuNo())
                                                && choice.menuItemNo().equals(i.menuItemNo())
                                                && choice.goodsNo().equals(i.goodsNo()))
                        .toList();
        if (catalog.size() != 1) throw conflict();
        var skus =
                catalog.getFirst().skus().stream()
                        .filter(s -> choice.skuNo().equals(s.skuNo()))
                        .toList();
        if (skus.size() != 1) throw conflict();
        String explicit = skus.getFirst().recipeNo();
        var selected = new ArrayList<Recipe>();
        for (var dep : menus.getFirst().dependencies())
            if ("RECIPE".equals(dep.kind())) {
                var revision = revisions.findRevision(entity, dep.revisionNo());
                if (revision == null
                        || !"RECIPE".equals(revision.getConfigKind())
                        || revision.getContentSchema() != 3
                        || !dep.configNo().equals(revision.getConfigNo())
                        || dep.revision() != revision.getRevision()
                        || !dep.contentHash().equals(revision.getContentHash())
                        || !PublicationDocuments.hash(json, revision.getDefinitionSnapshot())
                                .equals(dep.contentHash())) throw conflict();
                var body =
                        RecipePublicationDocuments.validate(
                                json, dep.configNo(), revision.getDefinitionSnapshot());
                RecipePublicationDocuments.scope(body, entity, store);
                if (choice.skuNo().equals(body.recipe().skuNo())
                        && (explicit == null
                                ? "DEFAULT".equals(body.recipe().recipeCode())
                                : explicit.equals(body.recipe().recipeNo())))
                    selected.add(new Recipe(dep.revisionNo(), body));
            }
        if (selected.isEmpty() && explicit == null) return null;
        // An explicit frozen recipe reference must resolve; a broken promise is not a normal
        // missing recipe.
        if (selected.size() != 1) throw conflict();
        return selected.getFirst();
    }

    /**
     * Same canonical envelope as the original inventory owner, with sorted normalized decimal
     * lines.
     */
    public static String fingerprint(Command command) {
        return InventoryProductionFacts.hash(command);
    }

    public static void validate(Command command, Receipt receipt) {
        if (receipt == null
                || !command.eventNo().equals(receipt.eventNo())
                || !fingerprint(command).equals(receipt.requestHash())
                || !Set.of("ABSENT", "UNKNOWN", "CONFIRMED", "REVERSED", "DISPOSED").contains(receipt.status())
                || (receipt.costMinor() == null) != (receipt.currency() == null)
                || receipt.currency() != null && !receipt.currency().matches("[A-Z]{3}")
                || receipt.costMinor() != null && receipt.costMinor() < 0) throw conflict();
        if ("ABSENT".equals(receipt.status())) {
            if (receipt.documentNo() != null
                    || !receipt.lines().isEmpty()
                    || receipt.costMinor() != null) throw conflict();
            return;
        }
        if ("CONFIRMED".equals(receipt.status()) || !receipt.lines().isEmpty()) {
            if (receipt.documentNo() == null
                    || receipt.documentNo().isBlank()
                    || receipt.lines().size() != command.lines().size()) throw conflict();
            var actual =
                    receipt.lines().stream()
                            .sorted(Comparator.comparing(InventoryProductionPort.Line::itemRef))
                            .toList();
            var expected =
                    command.lines().stream()
                            .sorted(Comparator.comparing(InventoryProductionPort.Line::itemRef))
                            .toList();
            for (int i = 0; i < actual.size(); i++) {
                var want = expected.get(i);
                var got = actual.get(i);
                if (!Objects.equals(want.itemRef(), got.itemRef())
                        || !Objects.equals(want.unit(), got.unit())
                        || !Objects.equals(want.definitionHash(), got.definitionHash())
                        || got.quantity() == null
                        || want.quantity().compareTo(got.quantity()) != 0) throw conflict();
            }
        }
    }

    private ConsumptionVO view(State state, Receipt receipt) {
        var use = state.use();
        String status = state.mark().status();
        var lines = use.items().stream().map(item -> line(item, status, receipt)).toList();
        boolean untracked = lines.stream().anyMatch(line -> "UNTRACKED".equals(line.status()));
        String evidence;
        if (untracked) {
            evidence = lines.stream().allMatch(line -> "UNTRACKED".equals(line.status()))
                    ? "WORKFLOW_ONLY_NO_STOCK" : "MIXED_STOCK_AND_WORKFLOW";
        } else {
            evidence = switch (status) {
                case "CONFIRMED" -> "INVENTORY_ISSUE_ONLY";
                case "DISPOSED" -> "INVENTORY_ISSUE_DISPOSED";
                case "REVERSED" -> "INVENTORY_ISSUE_REVERSED";
                case "NOT_REQUIRED" -> "EXCLUSIVE_PLAN_OTHER_PHASE";
                default -> lines.isEmpty() ? "THEORY_UNAVAILABLE:" + use.blockReason() : "THEORETICAL_ONLY";
            };
        }
        boolean costed = receipt != null && Set.of("CONFIRMED", "DISPOSED").contains(status);
        return new ConsumptionVO(state.row().getOperationNo(), use.eventNo(), use.purpose(), status,
                use.requestHash(), state.mark().documentNo(), use.businessDate(), use.occurredAt(), lines, evidence,
                !ProductionMarks.SETTLED.contains(status), costed ? receipt.costMinor() : null,
                costed ? receipt.currency() : null, state.row().getVersion());
    }

    private static LineVO line(ProductionUse.Item item, String status, Receipt receipt) {
        boolean settled = Set.of("CONFIRMED", "REVERSED", "DISPOSED").contains(status);
        var actual = receipt == null || !settled ? List.<InventoryProductionPort.IssuedLine>of()
                : receipt.issuedLines().stream().filter(line -> item.itemRef().equals(line.itemRef())).toList();
        if (actual.isEmpty())
            return new LineVO(item.lineNo(), item.componentPath(), item.itemRef(), item.theoryQty(), item.unit(),
                    item.recipeRevisionNo(), null, null, null, null, settled ? status : "PENDING");
        var currencies = actual.stream().map(InventoryProductionPort.IssuedLine::currency).distinct().toList();
        boolean costed = currencies.size() == 1 && actual.stream().allMatch(line -> line.costMinor() != null);
        boolean noStock = actual.stream().allMatch(line -> "NOT_TRACKED".equals(line.valuationStatus()));
        return new LineVO(item.lineNo(), item.componentPath(), item.itemRef(), item.theoryQty(), item.unit(),
                item.recipeRevisionNo(), actual.size() == 1 ? actual.getFirst().ledgerRef() : receipt.documentNo(),
                noStock ? null : actual.stream().map(InventoryProductionPort.IssuedLine::quantity)
                        .reduce(BigDecimal.ZERO, BigDecimal::add),
                costed ? actual.stream().mapToLong(InventoryProductionPort.IssuedLine::costMinor)
                        .reduce(0, Math::addExact) : null,
                costed ? currencies.getFirst() : null, noStock ? "UNTRACKED" : status);
    }

    private void scope(String entity, String store, String actor) {
        key(entity);
        key(store);
        key(actor);
        var card = stores.cards(List.of(store)).get(store);
        if (card == null || !entity.equals(card.entityNo()))
            throw BizException.of(ErrorCode.FORBIDDEN);
    }

    private void key(String value) {
        if (value == null || value.isBlank() || value.length() > 32)
            throw BizException.of(ErrorCode.BAD_REQUEST);
    }

    private void outside() {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Production workflow cannot join a caller transaction");
    }

    /** 同一事件同时处理两次时，后一次撞唯一键，重读一遍就好。 */
    private <T> T transaction(Supplier<T> work) {
        try {
            return once(work);
        } catch (DuplicateKeyException raced) {
            try {
                return once(work);
            } catch (ConcurrencyFailureException | DuplicateKeyException conflict) {
                throw conflict();
            }
        } catch (ConcurrencyFailureException conflict) {
            throw conflict();
        }
    }

    private <T> T once(Supplier<T> work) {
        return DataScopeContext.executeWithoutScope(() -> tx.execute(status -> work.get()));
    }

    private static BizException conflict() {
        return BizException.of(ErrorCode.CONFLICT);
    }

    private static BizException missing() {
        return BizException.of(ErrorCode.NOT_FOUND);
    }

    private static BizException unsupported() {
        return BizException.of(ErrorCode.ENTITLEMENT_FEATURE_UNAVAILABLE);
    }
}
