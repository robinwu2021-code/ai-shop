package ai.neargo.shop.food.service.impl;

import ai.neargo.shop.common.codec.Digests;
import ai.neargo.shop.food.service.support.DiningPostpayCheckout;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.event.outbox.PublishOptions;
import ai.neargo.shop.food.dto.PrintFactVO;
import ai.neargo.shop.food.entity.FnbKitchenTask;
import ai.neargo.shop.food.entity.FnbKitchenTicket;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbOrderLine;
import ai.neargo.shop.food.entity.FnbPrintFact;
import ai.neargo.shop.food.entity.FnbSettlement;
import ai.neargo.shop.food.entity.FnbStation;
import ai.neargo.shop.food.entity.FnbTable;
import ai.neargo.shop.food.entity.FnbTableOccupancy;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenTaskMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenTicketMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderComponentMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.PrintFactMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementMapper;
import ai.neargo.shop.food.mapper.FoodMappers.StationMapper;
import ai.neargo.shop.food.mapper.FoodMappers.StorePolicyMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOccupancyMapper;
import ai.neargo.shop.food.policy.KitchenTicketWords;
import ai.neargo.shop.food.policy.OrderLineDisplay;
import ai.neargo.shop.food.policy.OrderedSummary;
import ai.neargo.shop.food.service.FoodPrintService;
import ai.neargo.shop.food.service.support.BundleParts;
import ai.neargo.shop.food.service.support.LinePortions;
import ai.neargo.shop.food.service.support.NoticeTexts;
import ai.neargo.shop.food.service.support.PrepayDiningBatches;
import ai.neargo.shop.print.api.BusinessPrintFactReady;
import ai.neargo.shop.print.api.PrintFactRef;
import ai.neargo.shop.spi.food.CheckChanged;
import ai.neargo.shop.spi.food.DiningServiceEvent;
import ai.neargo.shop.spi.product.CatalogPriceSourcePort;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.user.StoreCardQueryPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Currency;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 餐饮接打印中心（TDD-餐饮点餐事件与旁路 P2a）：把出品单、加菜单、结帐单、预结单冻结成打印文档，存行业库
 * {@code fnb_print_fact}，再发「打印事实已就绪」让打印中心按门店策略与路由出纸。
 *
 * <p>只读出品、点单、结帐的表，只写打印事实这一张：存打印事实在行业事务里，发就绪事件在主库事务里，
 * 两步各是各的（模块间用状态加补偿）。发事件丢了，打印中心的对账扫描（{@code scan}）照样能找到这张单。
 * 同一来源同一工位只冻结一次（唯一键），重复投递读回原来那几张、再发一次就绪事件（打印中心按事实去重）。
 */
public class FoodPrintServiceImpl implements FoodPrintService {
    public static final String KITCHEN_RELEASE = "KITCHEN_RELEASE";
    public static final String KITCHEN_ADDITION = "KITCHEN_ADDITION";
    public static final String FOOD_SETTLEMENT = "FOOD_SETTLEMENT";
    public static final String FOOD_BILL = "FOOD_BILL";
    public static final String KITCHEN_VOID = "KITCHEN_VOID";
    public static final String KITCHEN_URGE = "KITCHEN_URGE";
    public static final String KITCHEN_HOLD = "KITCHEN_HOLD";
    public static final String KITCHEN_FIRE = "KITCHEN_FIRE";
    public static final String KITCHEN_REMAKE = "KITCHEN_REMAKE";
    public static final String KITCHEN_LOSS = "KITCHEN_LOSS";
    public static final String FOOD_TABLE_TRANSFER = "FOOD_TABLE_TRANSFER";
    public static final String FOOD_TABLE_COMBINE = "FOOD_TABLE_COMBINE";
    public static final String FOOD_CHECK_MERGE = "FOOD_CHECK_MERGE";
    public static final String FOOD_DISH_MOVE = "FOOD_DISH_MOVE";
    public static final String FOOD_BATCH_MOVE = "FOOD_BATCH_MOVE";
    /** 来源类型 → 打印场景（打印中心的场景目录一对一）。 */
    public static final Map<String, String> SCENE_OF = FoodPrintService.SCENE_OF;
    /** 来源类型 → 触发类型。 */
    public static final Map<String, String> TRIGGER_OF = Map.ofEntries(Map.entry(KITCHEN_RELEASE, "KITCHEN_RELEASED"),
            Map.entry(KITCHEN_ADDITION, "KITCHEN_ADDITION_RELEASED"),
            Map.entry(FOOD_SETTLEMENT, "FOOD_SETTLEMENT_CONFIRMED"), Map.entry(FOOD_BILL, "MANUAL_PRE_BILL"),
            Map.entry(KITCHEN_VOID, "KITCHEN_VOID_CONFIRMED"), Map.entry(KITCHEN_URGE, "KITCHEN_URGED"),
            Map.entry(KITCHEN_HOLD, "KITCHEN_HELD"), Map.entry(KITCHEN_FIRE, "KITCHEN_FIRED"),
            Map.entry(KITCHEN_REMAKE, "KITCHEN_REMADE"), Map.entry(KITCHEN_LOSS, "KITCHEN_LOSS_RECORDED"),
            Map.entry(FOOD_TABLE_TRANSFER, "FOOD_TABLE_TRANSFERRED"),
            Map.entry(FOOD_TABLE_COMBINE, "FOOD_TABLE_COMBINED"), Map.entry(FOOD_CHECK_MERGE, "FOOD_CHECK_MERGED"),
            Map.entry(FOOD_DISH_MOVE, "FOOD_DISHES_MOVED"), Map.entry(FOOD_BATCH_MOVE, "FOOD_BATCH_MOVED"));
    /** 后厨动作 → 来源类型；不在里面的动作不打单。 */
    private static final Map<String, String> TYPE_OF_ACTION = Map.of("VOID", KITCHEN_VOID, "URGE", KITCHEN_URGE,
            "HOLD", KITCHEN_HOLD, "FIRE", KITCHEN_FIRE, "REMAKE", KITCHEN_REMAKE, "LOSS", KITCHEN_LOSS);
    /** 菜搬到别桌的动作 → 来源类型。 */
    private static final Map<String, String> TYPE_OF_MOVE = Map.of("CHECK_MERGE", FOOD_CHECK_MERGE,
            "CHECK_LINE_SPLIT", FOOD_DISH_MOVE, "MOVE_LINES", FOOD_DISH_MOVE, "MOVE_BATCH", FOOD_BATCH_MOVE);
    /** 来源类型 → 单据自己的编号字段（打印场景目录里的必填项）。 */
    private static final Map<String, String> NUMBER_FIELD = Map.of(KITCHEN_VOID, "voidNo", KITCHEN_URGE, "urgeNo",
            KITCHEN_HOLD, "holdNo", KITCHEN_FIRE, "fireNo", KITCHEN_REMAKE, "remakeNo", KITCHEN_LOSS, "lossNo");
    /** 要写原因的单：原因字段、没填时写什么。 */
    private static final Map<String, Map.Entry<String, String>> REASON_FIELD = Map.of(
            KITCHEN_VOID, Map.entry("voidReason", "退菜"), KITCHEN_REMAKE, Map.entry("remakeReason", "重做"),
            KITCHEN_LOSS, Map.entry("lossReason", "报损"));
    private static final String MAIN = "MAIN";
    private static final String CHECK_PREFIX = "CHECK:";

    /** 出品单还没建好（出品与打印同时收到受理事件）：消费者据此稍后重试。 */
    public static final class NotReady extends RuntimeException {
        NotReady(String batchNo) {
            super("Kitchen ticket not ready: " + batchNo);
        }
    }

    /** 出品一侧的表（行业库，只读）。 */
    public record Kitchen(KitchenTicketMapper tickets, KitchenTaskMapper tasks, StationMapper stations) { }

    /** 点单一侧的表（只读）；{@code checks}、{@code portions} 用来认一道菜现在归哪桌、几份。 */
    public record Orders(OrderBatchMapper batches, OrderLineMapper lines, SettlementMapper settlements,
            CheckMapper checks, LinePortions portions, OrderComponentMapper components) { }

    /** 桌台与门店策略（行业库，只读）：桌号、时区；先付桌还在用餐的批次，用来认加菜。 */
    public record Places(TableOccupancyMapper occupancies, TableMapper tables, StorePolicyMapper policies,
            PrepayDiningBatches dining) { }

    private final PrintFactMapper facts;
    private final Kitchen kitchen;
    private final Orders orders;
    private final Places places;
    private final Supplier<StoreCardQueryPort> stores;
    private final Supplier<GoodsCatalogQueryPort> goods;
    private final Supplier<CatalogPriceSourcePort> markets;
    private final ObjectMapper json;
    private final TransactionTemplate industry;
    private final TransactionTemplate main;
    private final OutboxPublisher events;

    public FoodPrintServiceImpl(PrintFactMapper facts, Kitchen kitchen, Orders orders, Places places,
            Supplier<StoreCardQueryPort> stores, Supplier<GoodsCatalogQueryPort> goods,
            Supplier<CatalogPriceSourcePort> markets, ObjectMapper json, PlatformTransactionManager industry, PlatformTransactionManager main, OutboxPublisher events) {
        this.facts = facts;
        this.kitchen = kitchen;
        this.orders = orders;
        this.places = places;
        this.stores = stores;
        this.goods = goods;
        this.markets = markets;
        this.json = json;
        this.industry = new TransactionTemplate(industry);
        this.main = new TransactionTemplate(main);
        this.events = events;
    }

    /** 打印中心认的事实身份；发就绪事件和打印来源端口都用它。 */
    public static PrintFactRef ref(FnbPrintFact row) {
        return new PrintFactRef(Objects.requireNonNullElse(row.getTenantNo(), MAIN), row.getEntityNo(),
                row.getStoreNo(), row.getSourceType(), row.getPrintFactNo(), row.getBizRevision(), row.getScene(),
                row.getSnapshotHash());
    }

    /**
     * 受理的一批：按工位各冻结一张出品单。这桌的第一批是制作单（KITCHEN），之后的是加菜单（KITCHEN_ADD）。
     * 定时出品还没到点（没有出品单或出品单还是 SCHEDULED）不打；出品单还没建好抛 {@link NotReady}。
     */
    public List<PrintFactRef> kitchen(String entity, String store, String batchNo) {
        var existing = saved(entity, List.of(KITCHEN_RELEASE, KITCHEN_ADDITION), batchNo);
        if (!existing.isEmpty()) return announce(existing);
        var batch = batch(entity, store, batchNo);
        if (batch == null || !"ACCEPTED".equals(batch.getStatus())) return List.of();
        var head = makeTicket(entity, batchNo);
        if (head == null) {
            if (batch.getScheduledAt() != null) return List.of();
            throw new NotReady(batchNo);
        }
        if ("SCHEDULED".equals(head.getStatus())) return List.of();
        var made = kitchen.tasks().selectList(Wrappers.<FnbKitchenTask>lambdaQuery()
                .eq(FnbKitchenTask::getEntityNo, entity)
                .eq(FnbKitchenTask::getTicketNo, head.getTicketNo())
                .eq(FnbKitchenTask::getTaskRole, "MAKE")
                .orderByAsc(FnbKitchenTask::getId));
        if (made.isEmpty()) return List.of();
        var round = round(entity, store, batch);
        String original = originalRelease(entity, batch, round);
        var words = words(entity, store);
        var lines = new HashMap<String, FnbOrderLine>();
        orderLines(entity, List.of(batchNo)).forEach(line -> lines.put(line.getFoodLineNo(), line));
        var titles = titles(entity, store, lines.values().stream().map(FnbOrderLine::getGoodsNo).toList());
        var stationNames = stationNames(entity, made.stream().map(FnbKitchenTask::getStationNo).toList());
        var byStation = new TreeMap<String, List<FnbKitchenTask>>();
        made.forEach(task -> byStation.computeIfAbsent(task.getStationNo(), ignored -> new ArrayList<>()).add(task));
        var parts = parts(entity, made, lines);
        String table = tableLabel(entity, batch);
        // 定时出品按下厨这一刻记：受理可能在几小时前，中间改过打印设定的话，打印中心会当成设定之前的单不出
        Instant at = batch.getScheduledAt() == null ? utc(batch.getAcceptedAt()) : Instant.now();
        var rows = new ArrayList<FnbPrintFact>();
        byStation.forEach((station, tasks) -> {
            var fields = new TreeMap<String, Object>();
            fields.put("tableLabel", table);
            fields.put("stationNo", station);
            fields.put("stationName", stationNames.getOrDefault(station, station));
            fields.put("fulfillment", Objects.requireNonNullElse(batch.getFulfillment(), ""));
            ticketFields(fields, table, batch, round, words);
            if (original == null) {
                fields.put("releaseNo", head.getTicketNo());
            } else {
                fields.put("additionNo", head.getTicketNo());
                fields.put("originalReleaseNo", original);
            }
            var printed = new ArrayList<Map<String, Object>>();
            for (var task : tasks) {
                var line = lines.get(task.getFoodLineNo());
                var item = new TreeMap<String, Object>();
                item.put("lineRef", task.getTaskNo());
                item.put("title", title(line, titles));
                item.put("quantity", quantity(task.getQty()));
                item.put("unit", unit(line));
                describe(item, line, parts.get(task.getComponentNo()));
                if ("HELD".equals(task.getStatus())) prependNote(item, "等叫");
                printed.add(item);
            }
            orderNote(printed.getFirst(), lines.get(tasks.getFirst().getFoodLineNo()), words);
            bundleNotes(tasks, printed, parts, words);
            rows.add(fact(entity, store, original == null ? KITCHEN_RELEASE : KITCHEN_ADDITION, batchNo, station,
                    at, fields, Map.of("lines", printed)));
        });
        return announce(save(entity, rows));
    }

    /** 付清的后付结帐单：冻结一张结帐单（CHECKOUT）。不是后付一桌结帐、还没付清的不打。 */
    public List<PrintFactRef> checkout(String entity, String store, String settlementNo) {
        var existing = saved(entity, List.of(FOOD_SETTLEMENT), settlementNo);
        if (!existing.isEmpty()) return announce(existing);
        var settlement = orders.settlements().selectOne(Wrappers.<FnbSettlement>lambdaQuery()
                .eq(FnbSettlement::getTenantNo, MAIN)
                .eq(FnbSettlement::getEntityNo, entity)
                .eq(FnbSettlement::getStoreNo, store)
                .eq(FnbSettlement::getSettlementNo, settlementNo));
        if (settlement == null || !"SETTLED".equals(settlement.getStatus()) || !postpay(settlement)) return List.of();
        var bill = bill(settlement);
        var due = money(settlement.getDueAmount(), settlement.getCurrency());
        bill.fields().put("settlementNo", settlementNo);
        bill.fields().put("paidAmount", due);
        var payment = new TreeMap<String, Object>();
        payment.put("paymentNo", Objects.requireNonNullElse(settlement.getCoreCashierRef(), settlementNo));
        // 没有门店订单的是整桌全赠
        payment.put("methodLabel", settlement.getCoreCashierRef() == null
                ? bill.words().gift() : bill.words().storeOrder());
        payment.put("receivedAmount", due);
        bill.rest().put("payments", List.of(payment));
        // 结帐单没有记付清时刻的 UTC 栏位（更新时间按审计填充的本地时间），按收到付清事件的时刻记
        return announce(save(entity, List.of(fact(entity, store, FOOD_SETTLEMENT, settlementNo, "", Instant.now(),
                bill.fields(), bill.rest()))));
    }

    /**
     * 后厨对一条制作任务退菜、催菜、等叫、重做或报损：冻结一张对应的单，一张单就这一条任务的这次数量。
     * 叫起走 {@link #fire}；没带菜单的旧叫起事件按这一条任务出一张。
     * 原票号（{@code fields.originalTicketNo}）填同一批次同一工位出品单的打印事实号，打印中心据此查原票出纸状态；
     * 原出品单没冻结过（打印开得晚）时退回出品单号，打印中心查不到就记「原票结果待核实」照出。
     */
    public List<PrintFactRef> taskEvent(String entity, String store, String eventNo, String taskNo, String action,
            BigDecimal qty, String reason) {
        String type = action == null ? null : TYPE_OF_ACTION.get(action);
        if (type == null || eventNo == null || taskNo == null) return List.of();
        var existing = saved(entity, List.of(type), eventNo);
        if (!existing.isEmpty()) return announce(existing);
        var task = kitchen.tasks().selectOne(Wrappers.<FnbKitchenTask>lambdaQuery()
                .eq(FnbKitchenTask::getEntityNo, entity)
                .eq(FnbKitchenTask::getTaskNo, taskNo));
        if (task == null || !"MAKE".equals(task.getTaskRole())) return List.of();
        if (KITCHEN_FIRE.equals(type)) {
            var left = task.getQty().subtract(task.getVoidQty());
            return fire(entity, store, eventNo,
                    List.of(new DiningServiceEvent.Fired(taskNo, qty == null ? left : qty.min(left))));
        }
        var head = kitchen.tickets().selectOne(Wrappers.<FnbKitchenTicket>lambdaQuery()
                .eq(FnbKitchenTicket::getEntityNo, entity)
                .eq(FnbKitchenTicket::getTicketNo, task.getTicketNo()));
        if (head == null) return List.of();
        var batch = batch(entity, store, head.getBatchNo());
        if (batch == null) return List.of();
        String station = task.getStationNo();
        var line = orderLines(entity, List.of(batch.getBatchNo())).stream()
                .filter(l -> l.getFoodLineNo().equals(task.getFoodLineNo())).findFirst().orElse(null);
        var titles = titles(entity, store, line == null ? List.of() : List.of(line.getGoodsNo()));
        var fields = new TreeMap<String, Object>();
        fields.put("tableLabel", tableLabel(entity, batch));
        fields.put("stationNo", station);
        fields.put("stationName", stationNames(entity, List.of(station)).getOrDefault(station, station));
        fields.put("originalReleaseNo", head.getTicketNo());
        fields.put("originalTicketNo", originalFact(entity, batch.getBatchNo(), station, head.getTicketNo()));
        fields.put(NUMBER_FIELD.get(type), eventNo);
        if (!KITCHEN_HOLD.equals(type))
            ticketFields(fields, tableLabel(entity, batch), batch, round(entity, store, batch), words(entity, store));
        var why = REASON_FIELD.get(type);
        if (why != null) fields.put(why.getKey(), reason == null || reason.isBlank() ? why.getValue() : reason);
        var item = new TreeMap<String, Object>();
        item.put("lineRef", taskNo);
        item.put("title", title(line, titles));
        item.put("quantity", quantity(qty == null ? task.getQty() : qty));
        item.put("unit", unit(line));
        var parts = parts(entity, List.of(task), line == null ? Map.of() : Map.of(line.getFoodLineNo(), line));
        describe(item, line, parts.get(task.getComponentNo()));
        if (!parts.isEmpty()) bundleNotes(List.of(task), List.of(item), parts, words(entity, store));
        return announce(save(entity, List.of(fact(entity, store, type, eventNo, station, Instant.now(), fields,
                Map.of("lines", List.of(item))))));
    }

    /**
     * 一次叫起：每个工位一张，列出这次要做的菜和份数（叫起那一刻的，先退的已扣掉）。冻结前又整道退掉的不列，
     * 它另有退菜单。跨几批的不写第几批，原票取第一道菜那张。
     */
    public List<PrintFactRef> fire(String entity, String store, String eventNo, List<DiningServiceEvent.Fired> fired) {
        if (eventNo == null || fired == null || fired.isEmpty()) return List.of();
        var existing = saved(entity, List.of(KITCHEN_FIRE), eventNo);
        if (!existing.isEmpty()) return announce(existing);
        var quantities = new HashMap<String, BigDecimal>();
        fired.forEach(dish -> quantities.put(dish.taskNo(), dish.qty()));
        var tasks = kitchen.tasks().selectList(Wrappers.<FnbKitchenTask>lambdaQuery()
                .eq(FnbKitchenTask::getEntityNo, entity)
                .in(FnbKitchenTask::getTaskNo, quantities.keySet())
                .eq(FnbKitchenTask::getTaskRole, "MAKE")
                .ne(FnbKitchenTask::getStatus, "VOIDED")
                .orderByAsc(FnbKitchenTask::getId)).stream()
                .filter(task -> quantities.get(task.getTaskNo()).signum() > 0).toList();
        if (tasks.isEmpty()) return List.of();
        var batchOf = batchNos(entity, tasks);
        var words = words(entity, store);
        Instant at = Instant.now();
        return announce(save(entity, byStation(entity, store, tasks, batchOf.values(), (task, item) ->
                item.put("quantity", quantity(quantities.get(task.getTaskNo()))), (fields, station, dishes, printed) -> {
            var first = dishes.getFirst();
            String batchNo = batchOf.get(first.getTicketNo());
            var batch = batch(entity, store, batchNo);
            if (batch == null) return null;
            String table = tableLabel(entity, batch);
            fields.put("tableLabel", table);
            fields.put("fireNo", eventNo);
            fields.put("originalReleaseNo", first.getTicketNo());
            fields.put("originalTicketNo", originalFact(entity, batchNo, station, first.getTicketNo()));
            ticketFields(fields, table, batch, round(entity, store, batch), words);
            if (dishes.stream().map(task -> batchOf.get(task.getTicketNo())).distinct().count() > 1) {
                fields.remove("batchNo");
                fields.remove("batchSeq");
            }
            return fact(entity, store, KITCHEN_FIRE, eventNo, station, at, fields, Map.of("lines", printed));
        })));
    }

    /**
     * 换台：这桌现在的菜里，每个工位还没上桌的（目标量减上菜量减撤销量大于零，做好没端走的也算）合成一张换台单，
     * 告诉档口菜改送新桌。菜都上完的工位不出单；整桌都上完了就一张都不出。
     */
    public List<PrintFactRef> transfer(String entity, String store, String checkNo, String transferNo,
            List<String> fromTableNos, List<String> toTableNos) {
        return tablesChanged(entity, store, FOOD_TABLE_TRANSFER, checkNo, transferNo, fromTableNos, toTableNos);
    }

    /** 加桌：出单规则与 {@link #transfer} 相同，写「旧桌号 → 加完的桌号」。 */
    public List<PrintFactRef> combine(String entity, String store, String checkNo, String operationNo,
            List<String> fromTableNos, List<String> toTableNos) {
        return tablesChanged(entity, store, FOOD_TABLE_COMBINE, checkNo, operationNo, fromTableNos, toTableNos);
    }

    private List<PrintFactRef> tablesChanged(String entity, String store, String type, String checkNo,
            String operationNo, List<String> fromTableNos, List<String> toTableNos) {
        if (checkNo == null || operationNo == null) return List.of();
        var existing = saved(entity, List.of(type), operationNo);
        return existing.isEmpty()
                ? move(entity, store, type, operationNo, dishes(entity, store, checkNo), fromTableNos, toTableNos)
                : announce(existing);
    }

    /** 先付桌换桌：没有预点单，由发起换桌的一方给出跟着走的批次；出单规则与 {@link #transfer} 相同。 */
    public List<PrintFactRef> transferBatches(String entity, String store, List<String> batchNos, String transferNo,
            List<String> fromTableNos, List<String> toTableNos) {
        if (batchNos == null || transferNo == null) return List.of();
        var existing = saved(entity, List.of(FOOD_TABLE_TRANSFER), transferNo);
        return existing.isEmpty() ? move(entity, store, FOOD_TABLE_TRANSFER, transferNo,
                batchNos.stream().map(no -> new CheckChanged.Dish(no, null, null)).toList(), fromTableNos, toTableNos)
                : announce(existing);
    }

    /** 并帐、拆菜、移批次：只列搬走的菜里还没上桌的，其余与 {@link #transfer} 相同。 */
    public List<PrintFactRef> moved(String entity, String store, String action, String operationNo,
            CheckChanged.Moved moved) {
        String type = action == null ? null : TYPE_OF_MOVE.get(action);
        if (type == null || operationNo == null || moved == null) return List.of();
        var existing = saved(entity, List.of(type), operationNo);
        return existing.isEmpty() ? move(entity, store, type, operationNo, moved.dishes(), moved.fromTableNos(),
                moved.toTableNos()) : announce(existing);
    }

    /** 这桌现在的菜：并进来的算，拆走、移走的不算；按份分过的只算这桌的份。 */
    private List<CheckChanged.Dish> dishes(String entity, String store, String checkNo) {
        var owned = orders.checks().owned(entity, store, checkNo).stream().filter(d -> d.foodLineNo() != null).toList();
        var split = orders.portions().load(entity, owned.stream().map(CheckMapper.OwnedLine::batchNo).distinct().toList());
        return owned.stream().map(d -> new CheckChanged.Dish(d.batchNo(), d.foodLineNo(),
                split.dish(d.foodLineNo()).isEmpty() ? null : split.dish(d.foodLineNo()).stream()
                        .filter(p -> p.checkNo().equals(checkNo)).map(LinePortions.Portion::kept)
                        .reduce(BigDecimal.ZERO, BigDecimal::add))).toList();
    }

    private List<PrintFactRef> move(String entity, String store, String type, String operationNo,
            List<CheckChanged.Dish> dishes, List<String> fromTableNos, List<String> toTableNos) {
        if (dishes.isEmpty()) return List.of();
        var batchNos = dishes.stream().map(CheckChanged.Dish::batchNo).distinct().toList();
        var batchOf = new HashMap<String, String>();
        kitchen.tickets().selectList(Wrappers.<FnbKitchenTicket>lambdaQuery()
                .eq(FnbKitchenTicket::getEntityNo, entity)
                .in(FnbKitchenTicket::getBatchNo, batchNos))
                .forEach(ticket -> batchOf.put(ticket.getTicketNo(), ticket.getBatchNo()));
        if (batchOf.isEmpty()) return List.of();
        var whole = new HashSet<String>();
        var parts = new HashMap<String, CheckChanged.Dish>();
        for (var dish : dishes)
            if (dish.foodLineNo() == null) whole.add(dish.batchNo());
            else parts.merge(dish.foodLineNo(), dish, (x, y) -> new CheckChanged.Dish(x.batchNo(), x.foodLineNo(),
                    x.qty() == null || y.qty() == null ? null : x.qty().add(y.qty())));
        var ordered = new HashMap<String, BigDecimal>();
        if (parts.values().stream().anyMatch(dish -> dish.qty() != null))
            orderLines(entity, batchNos).forEach(line -> ordered.put(line.getFoodLineNo(), line.getQty()));
        var quantities = new HashMap<String, BigDecimal>();
        var open = kitchen.tasks().selectList(Wrappers.<FnbKitchenTask>lambdaQuery()
                .eq(FnbKitchenTask::getEntityNo, entity)
                .in(FnbKitchenTask::getTicketNo, batchOf.keySet())
                .eq(FnbKitchenTask::getTaskRole, "MAKE")
                .notIn(FnbKitchenTask::getStatus, List.of("SERVED", "VOIDED"))
                .orderByAsc(FnbKitchenTask::getId)).stream()
                .filter(task -> {
                    var part = parts.get(task.getFoodLineNo());
                    if (part == null && !whole.contains(batchOf.get(task.getTicketNo()))) return false;
                    var left = remaining(task);
                    if (part != null && part.qty() != null)
                        left = left.min(share(task.getQty(), part.qty(), ordered.get(task.getFoodLineNo())));
                    quantities.put(task.getTaskNo(), left);
                    return left.signum() > 0;
                }).toList();
        if (open.isEmpty()) return List.of();
        String from = tableLabels(entity, fromTableNos);
        String to = tableLabels(entity, toTableNos);
        var words = words(entity, store);
        Instant at = Instant.now();
        return announce(save(entity, byStation(entity, store, open, batchNos, (task, item) -> {
            item.put("quantity", quantity(quantities.get(task.getTaskNo())));
            if ("HELD".equals(task.getStatus())) prependNote(item, "等叫");
        }, (fields, station, tasks, printed) -> {
            fields.put("transferNo", operationNo);
            fields.put("fromTableLabel", from);
            fields.put("toTableLabel", to);
            fields.put("placeTitle", words.move(from, to));
            fields.put("diningMode", words.dineIn());
            if (words.traditional()) fields.put("locale", "zh-Hant");
            return fact(entity, store, type, operationNo, station, at, fields, Map.of("lines", printed));
        })));
    }

    /** 一道菜点了 {@code ordered} 份、其中 {@code part} 份归这边时，这条任务该算几份（套餐里一份可能做几个）。 */
    private static BigDecimal share(BigDecimal task, BigDecimal part, BigDecimal ordered) {
        if (ordered == null || ordered.signum() <= 0) return task;
        return task.multiply(part).divide(ordered, 3, RoundingMode.HALF_UP);
    }

    /** 一个工位的一张票：写票头各栏；返回空就不出这张。 */
    private interface StationTicket {
        FnbPrintFact of(TreeMap<String, Object> fields, String station, List<FnbKitchenTask> tasks,
                List<Map<String, Object>> printed);
    }

    /** 任务按工位分开，各列出菜名、选项、备注，再由 {@code ticket} 写成一张票；{@code each} 填份数和提醒字。 */
    private List<FnbPrintFact> byStation(String entity, String store, List<FnbKitchenTask> tasks,
            Collection<String> batchNos, BiConsumer<FnbKitchenTask, Map<String, Object>> each, StationTicket ticket) {
        var lines = new HashMap<String, FnbOrderLine>();
        orderLines(entity, batchNos.stream().distinct().toList()).forEach(line -> lines.put(line.getFoodLineNo(), line));
        var titles = titles(entity, store, lines.values().stream().map(FnbOrderLine::getGoodsNo).toList());
        var stationNames = stationNames(entity, tasks.stream().map(FnbKitchenTask::getStationNo).toList());
        var parts = parts(entity, tasks, lines);
        var words = parts.isEmpty() ? null : words(entity, store);
        var grouped = new TreeMap<String, List<FnbKitchenTask>>();
        tasks.forEach(task -> grouped.computeIfAbsent(task.getStationNo(), ignored -> new ArrayList<>()).add(task));
        var rows = new ArrayList<FnbPrintFact>();
        grouped.forEach((station, dishes) -> {
            var printed = new ArrayList<Map<String, Object>>();
            for (var task : dishes) {
                var line = lines.get(task.getFoodLineNo());
                var item = new TreeMap<String, Object>();
                item.put("lineRef", task.getTaskNo());
                item.put("title", title(line, titles));
                item.put("unit", unit(line));
                describe(item, line, parts.get(task.getComponentNo()));
                each.accept(task, item);
                printed.add(item);
            }
            bundleNotes(dishes, printed, parts, words);
            var fields = new TreeMap<String, Object>();
            fields.put("stationNo", station);
            fields.put("stationName", stationNames.getOrDefault(station, station));
            var row = ticket.of(fields, station, dishes, printed);
            if (row != null) rows.add(row);
        });
        return rows;
    }

    /** 这些任务各自的出品单属于哪一批。 */
    private Map<String, String> batchNos(String entity, List<FnbKitchenTask> tasks) {
        var result = new HashMap<String, String>();
        kitchen.tickets().selectList(Wrappers.<FnbKitchenTicket>lambdaQuery()
                .eq(FnbKitchenTicket::getEntityNo, entity)
                .in(FnbKitchenTicket::getTicketNo, tasks.stream().map(FnbKitchenTask::getTicketNo).distinct().toList()))
                .forEach(ticket -> result.put(ticket.getTicketNo(), ticket.getBatchNo()));
        return result;
    }

    @Override
    public void freezeTaskEvent(String entity, String store, String eventNo, String taskNo, String action,
            BigDecimal qty, String reason) {
        taskEvent(entity, store, eventNo, taskNo, action, qty, reason);
    }

    @Override
    public void freezeFire(String entity, String store, String eventNo, List<DiningServiceEvent.Fired> fired) {
        fire(entity, store, eventNo, fired);
    }

    @Override
    public void freezeTransfer(String entity, String store, String checkNo, String transferNo,
            List<String> fromTableNos, List<String> toTableNos) {
        transfer(entity, store, checkNo, transferNo, fromTableNos, toTableNos);
    }

    @Override
    public void freezeCombine(String entity, String store, String checkNo, String operationNo,
            List<String> fromTableNos, List<String> toTableNos) {
        combine(entity, store, checkNo, operationNo, fromTableNos, toTableNos);
    }

    @Override
    public void freezeMoved(String entity, String store, String action, String operationNo,
            CheckChanged.Moved moved) {
        moved(entity, store, action, operationNo, moved);
    }

    @Override
    public void freezeBatchTransfer(String entity, String store, List<String> batchNos, String transferNo,
            List<String> fromTableNos, List<String> toTableNos) {
        transferBatches(entity, store, batchNos, transferNo, fromTableNos, toTableNos);
    }

    /**
     * 厨房票的版式要的几样：最大的那行字（几号桌、外带几号）、称呼、用餐方式、是哪一批、第几批。
     * 完整批次号留在快照里，票上只印末四码。等叫单还是通用版式，不写这些；换台单自己写新旧桌号。
     */
    private static void ticketFields(Map<String, Object> fields, String table, FnbOrderBatch batch, List<String> round,
            KitchenTicketWords words) {
        String fulfillment = batch.getFulfillment();
        String mode = diningMode(fulfillment, words);
        if (takeaway(batch)) {
            fields.put("placeTitle", mode + " " + shortNo(batch));
            putText(fields, "callName", OrderedSummary.read(batch.getFrozenRequest()).callName());
        } else fields.put("placeTitle", table.equals(diningMode(fulfillment)) ? mode : words.table(table));
        fields.put("diningMode", mode);
        fields.put("batchNo", batch.getBatchNo());
        int at = round.indexOf(batch.getBatchNo());
        fields.put("batchSeq", at < 0 ? round.size() + 1 : at + 1);
        if (words.traditional()) fields.put("locale", "zh-Hant");
    }

    private KitchenTicketWords words(String entity, String store) {
        return KitchenTicketWords.of(NoticeTexts.traditional(markets, entity, store));
    }

    /** 还没上桌的量：目标量减上菜量减撤销量。 */
    private static BigDecimal remaining(FnbKitchenTask task) {
        return task.getQty().subtract(task.getServedQty()).subtract(task.getVoidQty());
    }

    /** 同一批次同一工位出品单（制作单或加菜单）的打印事实号；没冻结过时退回出品单号。 */
    private String originalFact(String entity, String batchNo, String station, String ticketNo) {
        var rows = facts.selectList(Wrappers.<FnbPrintFact>lambdaQuery()
                .eq(FnbPrintFact::getTenantNo, MAIN)
                .eq(FnbPrintFact::getEntityNo, entity)
                .in(FnbPrintFact::getSourceType, List.of(KITCHEN_RELEASE, KITCHEN_ADDITION))
                .eq(FnbPrintFact::getSourceNo, batchNo)
                .eq(FnbPrintFact::getStationNo, station));
        return rows.isEmpty() ? ticketNo : rows.getFirst().getPrintFactNo();
    }

    @Override
    public boolean freezeKitchen(String entity, String store, String batchNo) {
        try {
            kitchen(entity, store, batchNo);
            return true;
        } catch (NotReady notReady) {
            return false;
        }
    }

    @Override
    public void freezeCheckout(String entity, String store, String settlementNo) {
        checkout(entity, store, settlementNo);
    }

    /**
     * 预结单只冻结，不发就绪事件：打印中心的预结单不自动出纸，由店员按回来的单据号经打印中心的打印请求出纸。
     * 结帐单冻结后内容不再变，同一张结帐单只冻结一次。
     */
    @Override
    public PrintFactVO preBill(String entity, String store, String checkNo) {
        var settlement = orders.settlements().selectOne(Wrappers.<FnbSettlement>lambdaQuery()
                .eq(FnbSettlement::getTenantNo, MAIN)
                .eq(FnbSettlement::getEntityNo, entity)
                .eq(FnbSettlement::getStoreNo, store)
                .eq(FnbSettlement::getQuoteRef, CHECK_PREFIX + checkNo)
                .eq(FnbSettlement::getStatus, "COLLECTING"));
        if (settlement == null || settlement.getRequestSnapshot() == null) throw BizException.of(ErrorCode.CONFLICT);
        var existing = saved(entity, List.of(FOOD_BILL), settlement.getSettlementNo());
        if (existing.isEmpty()) {
            var bill = bill(settlement);
            bill.fields().put("billRevision", settlement.getSettlementNo());
            existing = save(entity, List.of(fact(entity, store, FOOD_BILL, settlement.getSettlementNo(), "",
                    Instant.now(), bill.fields(), bill.rest())));
        }
        var row = existing.getFirst();
        return new PrintFactVO(row.getPrintFactNo(), row.getSourceType(), row.getSourceNo(), row.getScene(),
                row.getBizRevision());
    }

    /** 结帐单与预结单共用的部分：桌号、应收、币种、明细行（取自结帐时冻结的门店订单行）。 */
    private record Bill(Map<String, Object> fields, Map<String, Object> rest, KitchenTicketWords words) { }

    private Bill bill(FnbSettlement settlement) {
        JsonNode frozen = json.readTree(settlement.getRequestSnapshot());
        String checkNo = frozen.path("checkNo").asString(null);
        String currency = settlement.getCurrency();
        var words = words(settlement.getEntityNo(), settlement.getStoreNo());
        var sold = new ArrayList<IndustryStoreOrderPort.Line>();
        for (var node : frozen.path("lines")) sold.add(json.treeToValue(node, IndustryStoreOrderPort.Line.class));
        var given = new ArrayList<DiningPostpayCheckout.Gift>();
        for (var node : frozen.path("gifts")) given.add(json.treeToValue(node, DiningPostpayCheckout.Gift.class));
        var dishes = new HashMap<String, FnbOrderLine>();
        var sources = new HashMap<String, FnbOrderLine>();
        // 同一批里同一商品选得不一样时，合并后分不清是哪一份，选项就不印
        var variants = new HashMap<String, Set<String>>();
        for (var line : orderLines(settlement.getEntityNo(),
                Stream.concat(sold.stream().map(IndustryStoreOrderPort.Line::sourceBatchNo),
                        given.stream().map(DiningPostpayCheckout.Gift::batchNo)).filter(Objects::nonNull).distinct()
                        .toList())) {
            dishes.put(line.getFoodLineNo(), line);
            String key = line.getBatchNo() + "|" + line.getSkuNo();
            sources.putIfAbsent(key, line);
            variants.computeIfAbsent(key, ignored -> new HashSet<>()).add(display(line).optionText());
        }
        var titles = titles(settlement.getEntityNo(), settlement.getStoreNo(),
                dishes.values().stream().map(FnbOrderLine::getGoodsNo).toList());
        var printed = new ArrayList<Map<String, Object>>();
        for (int i = 0; i < sold.size(); i++) {
            var line = sold.get(i);
            var source = sources.get(key(line));
            var item = new TreeMap<String, Object>();
            // 整桌附加费不属于哪一批
            item.put("lineRef", (line.sourceBatchNo() == null ? "FEE" : line.sourceBatchNo()) + ":" + (i + 1));
            item.put("title", line.name() != null && !line.name().isBlank() ? line.name()
                    : title(source, titles, words));
            item.put("quantity", String.valueOf(line.quantity()));
            item.put("unit", unit(source));
            if (variants.getOrDefault(key(line), Set.of()).size() == 1)
                putText(item, "variant", variants.get(key(line)).iterator().next());
            item.put("lineAmount", money(line.amountMinor(), currency));
            printed.add(item);
        }
        for (var gift : given) {
            var source = dishes.get(gift.foodLineNo());
            var item = new TreeMap<String, Object>();
            item.put("lineRef", gift.batchNo() + ":" + (printed.size() + 1));
            item.put("title", title(source, titles, words) + "（" + words.gift() + "）");
            item.put("quantity", String.valueOf(gift.quantity()));
            item.put("unit", unit(source));
            if (source != null) putText(item, "variant", display(source).optionText());
            item.put("lineAmount", money(0L, currency));
            printed.add(item);
        }
        var fields = new TreeMap<String, Object>();
        String mode = checkNo == null ? Fulfillments.STORE_PICKUP : Fulfillments.DINE_IN;
        String table = tableLabel(settlement.getEntityNo(), checkNo, mode);
        // 没有桌的写用餐方式，跟着票面用简体或繁体
        fields.put("tableLabel", table.equals(diningMode(mode)) ? diningMode(mode, words) : table);
        if (words.traditional()) fields.put("locale", "zh-Hant");
        fields.put("receivableAmount", money(settlement.getDueAmount(), currency));
        var rest = new TreeMap<String, Object>();
        rest.put("currency", currency);
        rest.put("lines", printed);
        return new Bill(fields, rest, words);
    }

    /** 冻结一张：先定单据号，文档里的 {@code source.factNo} 就是它。 */
    private FnbPrintFact fact(String entity, String store, String type, String sourceNo, String station, Instant at,
            Map<String, Object> fields, Map<String, Object> rest) {
        String factNo = BizKey.next("FPRT");
        var storeBlock = new TreeMap<String, Object>();
        storeBlock.put("name", storeName(store));
        storeBlock.put("timezone", timezone(entity, store));
        var source = new TreeMap<String, Object>();
        source.put("type", type);
        source.put("no", sourceNo);
        source.put("factNo", factNo);
        source.put("revision", "1");
        source.put("occurredAt", at.truncatedTo(ChronoUnit.SECONDS).toString());
        var document = new TreeMap<String, Object>(rest);
        document.put("scene", SCENE_OF.get(type));
        document.put("payloadSchemaVersion", 1);
        document.put("store", storeBlock);
        document.put("source", source);
        document.put("fields", fields);
        String snapshot = json.writeValueAsString(document);
        var row = new FnbPrintFact();
        row.setTenantNo(MAIN);
        row.setEntityNo(entity);
        row.setPrintFactNo(factNo);
        row.setStoreNo(store);
        row.setSourceType(type);
        row.setSourceNo(sourceNo);
        row.setStationNo(station);
        row.setScene(SCENE_OF.get(type));
        row.setTriggerType(TRIGGER_OF.get(type));
        row.setBizRevision("1");
        row.setSnapshot(snapshot);
        row.setSnapshotHash(Digests.sha256Hex(snapshot));
        row.setOccurredAt(LocalDateTime.ofInstant(at, ZoneOffset.UTC));
        return row;
    }

    /** 存在行业事务里；另一次投递先存了（唯一键冲突）就以它为准，读回已存的。 */
    private List<FnbPrintFact> save(String entity, List<FnbPrintFact> rows) {
        if (rows.isEmpty()) return List.of();
        try {
            industry.executeWithoutResult(status -> rows.forEach(facts::insert));
        } catch (DuplicateKeyException raced) {
            // 并发的另一次投递已冻结同一来源同一工位：下面读回它存的那几张
        }
        var first = rows.getFirst();
        return saved(entity, List.of(first.getSourceType()), first.getSourceNo());
    }

    /** 在主库事务里发「打印事实已就绪」；没装发件箱时不发（打印中心靠对账扫描补）。 */
    private List<PrintFactRef> announce(List<FnbPrintFact> rows) {
        var refs = rows.stream().map(FoodPrintServiceImpl::ref).toList();
        if (events == null || refs.isEmpty()) return refs;
        main.executeWithoutResult(status -> rows.forEach(row -> events.publish(
                new BusinessPrintFactReady(row.getSourceNo(), ref(row)),
                new PublishOptions("FOOD:PRINT:" + row.getSourceNo(), 1))));
        return refs;
    }

    private List<FnbPrintFact> saved(String entity, Collection<String> types, String sourceNo) {
        return facts.selectList(Wrappers.<FnbPrintFact>lambdaQuery()
                .eq(FnbPrintFact::getTenantNo, MAIN)
                .eq(FnbPrintFact::getEntityNo, entity)
                .in(FnbPrintFact::getSourceType, types)
                .eq(FnbPrintFact::getSourceNo, sourceNo)
                .orderByAsc(FnbPrintFact::getStationNo, FnbPrintFact::getPrintFactNo));
    }

    private FnbOrderBatch batch(String entity, String store, String batchNo) {
        return orders.batches().selectOne(Wrappers.<FnbOrderBatch>lambdaQuery()
                .eq(FnbOrderBatch::getTenantNo, MAIN)
                .eq(FnbOrderBatch::getEntityNo, entity)
                .eq(FnbOrderBatch::getStoreNo, store)
                .eq(FnbOrderBatch::getBatchNo, batchNo));
    }

    private FnbKitchenTicket makeTicket(String entity, String batchNo) {
        var heads = kitchen.tickets().selectList(Wrappers.<FnbKitchenTicket>lambdaQuery()
                .eq(FnbKitchenTicket::getEntityNo, entity)
                .eq(FnbKitchenTicket::getBatchNo, batchNo)
                .eq(FnbKitchenTicket::getKind, "MAKE")
                .orderByAsc(FnbKitchenTicket::getId));
        return heads.isEmpty() ? null : heads.getFirst();
    }

    /** 这桌第一批的出品单号；这一批就是第一批（或没有桌）时为 null。第一批还没建出品单时记它的批次号。 */
    private String originalRelease(String entity, FnbOrderBatch batch, List<String> round) {
        String first = round.isEmpty() ? null : round.getFirst();
        if (first == null || first.equals(batch.getBatchNo())) return null;
        var head = makeTicket(entity, first);
        return head == null ? first : head.getTicketNo();
    }

    /**
     * 这桌这一餐受理过的各批，先后按受理时间定，与投递早晚无关。先付桌没有预点单，只在还在用餐的批次里找，
     * 上一桌客人的不算；没有桌的只有它自己。
     */
    private List<String> round(String entity, String store, FnbOrderBatch batch) {
        if (batch.getCheckNo() != null)
            return orders.batches().selectList(Wrappers.<FnbOrderBatch>lambdaQuery()
                    .eq(FnbOrderBatch::getTenantNo, MAIN)
                    .eq(FnbOrderBatch::getEntityNo, entity)
                    .eq(FnbOrderBatch::getStoreNo, store)
                    .eq(FnbOrderBatch::getCheckNo, batch.getCheckNo())
                    .isNotNull(FnbOrderBatch::getAcceptedAt)
                    .orderByAsc(FnbOrderBatch::getAcceptedAt, FnbOrderBatch::getId)).stream()
                    .map(FnbOrderBatch::getBatchNo).toList();
        String table = PrepayDiningBatches.tableOf(batch);
        var seated = table == null ? List.<String>of() : places.dining().dining(entity, store, table).stream()
                .filter(b -> b.getAcceptedAt() != null)
                .sorted(Comparator.comparing(FnbOrderBatch::getAcceptedAt).thenComparing(FnbOrderBatch::getId))
                .map(FnbOrderBatch::getBatchNo).toList();
        // 这一批自己已不在用餐范围里（投递晚了很久）：认不出原单，当新单打
        return seated.contains(batch.getBatchNo()) ? seated : List.of(batch.getBatchNo());
    }

    private List<FnbOrderLine> orderLines(String entity, List<String> batchNos) {
        if (batchNos.isEmpty()) return List.of();
        return orders.lines().selectList(Wrappers.<FnbOrderLine>lambdaQuery()
                .eq(FnbOrderLine::getEntityNo, entity)
                .in(FnbOrderLine::getBatchNo, batchNos)
                .orderByAsc(FnbOrderLine::getFoodLineNo));
    }

    /** 商品名取商品目录；目录不可用时退回商品号（出品单照打，不因名称卡住后厨）。 */
    private Map<String, String> titles(String entity, String store, List<String> goodsNos) {
        var wanted = goodsNos.stream().filter(Objects::nonNull).distinct().toList();
        var catalog = goods.get();
        if (wanted.isEmpty() || catalog == null) return Map.of();
        var result = new HashMap<String, String>();
        catalog.getGoodsBatch(entity, store, wanted).forEach(g -> result.put(g.goodsNo(), g.title()));
        return result;
    }

    private static String title(FnbOrderLine line, Map<String, String> titles) {
        return title(line, titles, KitchenTicketWords.of(false));
    }

    private static String title(FnbOrderLine line, Map<String, String> titles, KitchenTicketWords words) {
        if (line == null) return words.food();
        String title = line.getGoodsNo() == null ? null : titles.get(line.getGoodsNo());
        if (title != null && !title.isBlank()) return title;
        return Objects.requireNonNullElse(line.getGoodsNo(), Objects.requireNonNullElse(line.getSkuNo(), words.food()));
    }

    private static String key(IndustryStoreOrderPort.Line line) {
        return line.sourceBatchNo() + "|" + line.skuNo();
    }

    private OrderLineDisplay display(FnbOrderLine line) {
        return OrderLineDisplay.read(json, line == null ? null : line.getDisplaySnapshot());
    }

    /** 厨房看的一行：选了什么印在菜名后，菜的备注印在下一行（打印约定的 variant、preparationNote）。 */
    private void describe(Map<String, Object> item, FnbOrderLine line, BundleParts.Part part) {
        var display = display(line);
        if (part != null) item.put("title", part.dish());
        putText(item, "variant", part == null ? display.optionText() : part.tastes());
        putText(item, "preparationNote", display.note());
    }

    /** 任务里属于套餐的几样（组成编号 → 那一样）；没有套餐是空的。 */
    private Map<String, BundleParts.Part> parts(String entity, List<FnbKitchenTask> tasks,
            Map<String, FnbOrderLine> lines) {
        return BundleParts.load(orders.components(), json, entity,
                tasks.stream().map(FnbKitchenTask::getComponentNo).toList(), no -> {
                    var line = lines.get(no);
                    return line == null ? null : new BundleParts.Line(line.getQty(), line.getDisplaySnapshot());
                });
    }

    /** 套餐的其余菜印成小字；同一份套餐在这张票上有几样的，只印在最后一样下面。 */
    private static void bundleNotes(List<FnbKitchenTask> tasks, List<? extends Map<String, Object>> printed,
            Map<String, BundleParts.Part> parts, KitchenTicketWords words) {
        if (parts.isEmpty()) return;
        var last = new HashMap<String, Integer>();
        var together = new HashMap<String, List<String>>();
        for (int i = 0; i < tasks.size(); i++) {
            var part = parts.get(tasks.get(i).getComponentNo());
            if (part == null) continue;
            last.put(tasks.get(i).getFoodLineNo(), i);
            together.computeIfAbsent(tasks.get(i).getFoodLineNo(), ignored -> new ArrayList<>()).add(part.skuNo());
        }
        last.forEach((line, i) -> {
            var part = parts.get(tasks.get(i).getComponentNo());
            var item = printed.get(i);
            var here = together.get(line);
            String text = words.bundle(here.size(), part.sets(new BigDecimal((String) item.get("quantity"))),
                    part.others(new HashSet<>(here)).stream().map(OrderLineDisplay.BundleDish::text).toList());
            item.merge("preparationNote", text, (note, ignored) -> note + "；" + text);
        });
    }

    /** 整单备注没有单独的栏位，印在每张单第一道菜的备注里。 */
    private void orderNote(Map<String, Object> first, FnbOrderLine line, KitchenTicketWords words) {
        var display = display(line);
        if (display.orderNote() == null) return;
        first.put("preparationNote", (display.note() == null ? "" : display.note() + "；")
                + words.orderNote() + display.orderNote());
    }

    private static void prependNote(Map<String, Object> item, String mark) {
        item.merge("preparationNote", mark, (note, ignored) -> mark + "；" + note);
    }

    private static void putText(Map<String, Object> item, String field, String value) {
        if (value != null && !value.isBlank()) item.put(field, value);
    }

    private static String unit(FnbOrderLine line) {
        return line == null || line.getUnit() == null || line.getUnit().isBlank() ? "份" : line.getUnit();
    }

    private Map<String, String> stationNames(String entity, List<String> stationNos) {
        var wanted = stationNos.stream().filter(Objects::nonNull).distinct().toList();
        if (wanted.isEmpty()) return Map.of();
        var result = new HashMap<String, String>();
        kitchen.stations().selectList(Wrappers.<FnbStation>lambdaQuery()
                .eq(FnbStation::getEntityNo, entity)
                .in(FnbStation::getStationNo, wanted))
                .forEach(station -> result.put(station.getStationNo(), station.getName()));
        return result;
    }

    /**
     * 批次的桌号：有预点单按现在坐的桌；先付堂食没有预点单，按批次记的桌；都没有写用餐方式。
     * 外带没有桌，写店员手机上那个外带号（批次号末四位）和下单时留的称呼，厨房才分得出是谁的。
     */
    private String tableLabel(String entity, FnbOrderBatch batch) {
        if (takeaway(batch)) {
            String name = OrderedSummary.read(batch.getFrozenRequest()).callName();
            return diningMode(batch.getFulfillment()) + " " + shortNo(batch) + (name == null ? "" : " " + name);
        }
        String table = batch.getCheckNo() == null ? PrepayDiningBatches.tableOf(batch) : null;
        return table == null ? tableLabel(entity, batch.getCheckNo(), batch.getFulfillment())
                : tableLabels(entity, List.of(table));
    }

    /** 这桌坐的桌号（并台用 + 连起来）；没有桌（外带、自取）时写用餐方式。 */
    private String tableLabel(String entity, String checkNo, String fulfillment) {
        if (checkNo != null) {
            var seated = places.occupancies().selectList(Wrappers.<FnbTableOccupancy>lambdaQuery()
                    .eq(FnbTableOccupancy::getEntityNo, entity)
                    .eq(FnbTableOccupancy::getCheckNo, checkNo)
                    .orderByAsc(FnbTableOccupancy::getStartedAt, FnbTableOccupancy::getId));
            var live = seated.stream().filter(o -> o.getEndedAt() == null).toList();
            var tableNos = (live.isEmpty() ? seated : live).stream().map(FnbTableOccupancy::getTableNo).distinct()
                    .toList();
            if (!tableNos.isEmpty()) return tableLabels(entity, tableNos);
        }
        return diningMode(fulfillment);
    }

    /** 桌号列表的显示名（桌码，没有就桌名），并台用 + 连起来；空列表写「—」。 */
    private String tableLabels(String entity, List<String> tableNos) {
        var wanted = tableNos == null ? List.<String>of()
                : tableNos.stream().filter(Objects::nonNull).distinct().toList();
        if (wanted.isEmpty()) return "—";
        var codes = new LinkedHashMap<String, String>();
        wanted.forEach(no -> codes.put(no, no));
        places.tables().selectList(Wrappers.<FnbTable>lambdaQuery()
                .eq(FnbTable::getEntityNo, entity)
                .in(FnbTable::getTableNo, wanted))
                .forEach(t -> codes.put(t.getTableNo(), t.getCode() != null ? t.getCode()
                        : Objects.requireNonNullElse(t.getName(), t.getTableNo())));
        return String.join("+", codes.values());
    }

    /** 外带：没有桌，也没有预点单。 */
    private static boolean takeaway(FnbOrderBatch batch) {
        return batch.getCheckNo() == null && pickup(batch.getFulfillment());
    }

    /** 店员手机上看到的外带号。 */
    private static String shortNo(FnbOrderBatch batch) {
        String no = batch.getBatchNo();
        return no.substring(Math.max(0, no.length() - 4));
    }

    private static boolean pickup(String fulfillment) {
        return fulfillment != null && (fulfillment.endsWith("PICKUP") || "TAKEAWAY".equals(fulfillment));
    }

    private static String diningMode(String fulfillment) {
        return diningMode(fulfillment, KitchenTicketWords.of(false));
    }

    private static String diningMode(String fulfillment, KitchenTicketWords words) {
        if (fulfillment == null || Fulfillments.DINE_IN.equals(fulfillment)) return words.dineIn();
        if (pickup(fulfillment)) return words.takeaway();
        if (fulfillment.endsWith("DELIVERY")) return words.delivery();
        return fulfillment;
    }

    private String storeName(String store) {
        var cards = stores.get();
        var card = cards == null ? null : cards.cards(List.of(store)).get(store);
        return card == null || card.storeName() == null || card.storeName().isBlank() ? store : card.storeName();
    }

    /** 门店时区取门店策略；没配或配错时用 UTC（打印中心按它格式化时间，非法时区会让整张单出不来）。 */
    private String timezone(String entity, String store) {
        var policy = places.policies().current(entity, store);
        String zone = policy == null ? null : policy.getTimezone();
        try {
            return zone == null ? "UTC" : ZoneId.of(zone).getId();
        } catch (RuntimeException invalid) {
            return "UTC";
        }
    }

    private static boolean postpay(FnbSettlement settlement) {
        return DiningPostpayCheckout.owns(settlement) && settlement.getRequestSnapshot() != null;
    }

    private static Map<String, Object> money(Long minor, String currency) {
        var money = new TreeMap<String, Object>();
        money.put("currency", currency);
        money.put("minor", String.valueOf(minor == null ? 0L : minor));
        money.put("scale", Currency.getInstance(currency).getDefaultFractionDigits());
        return money;
    }

    private static String quantity(BigDecimal qty) {
        return qty == null ? "0" : qty.stripTrailingZeros().toPlainString();
    }

    private static Instant utc(LocalDateTime at) {
        return at == null ? Instant.now() : at.toInstant(ZoneOffset.UTC);
    }
}
