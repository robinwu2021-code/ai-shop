package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.KitchenContracts.CoreLineScope;
import ai.neargo.shop.food.dto.KitchenContracts.CustodyReceiptVO;
import ai.neargo.shop.food.dto.KitchenContracts.CustodySourceLine;
import ai.neargo.shop.food.dto.KitchenContracts.HandoverLine;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper;
import ai.neargo.shop.food.service.KitchenTaskService;
import ai.neargo.shop.food.service.support.HandoverReports;
import ai.neargo.shop.spi.trade.IndustryFulfillmentPort;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.ObjectMapper;

/** 上菜后报零售与补报（TDD-餐饮上菜后回报零售的补报 §5）；行业库用 H2，零售与厨房记录是内存里的替身。 */
class HandoverReportsTest {
    private static final Instant NOW = Instant.parse("2026-12-24T12:00:00Z");

    private final ObjectMapper json = new ObjectMapper();
    private final Map<String, List<CustodyReceiptVO>> handovers = new HashMap<>();
    private final Retail retail = new Retail();
    private final ReturnItemMapper returns = mock(ReturnItemMapper.class);
    private JdbcTemplate sql;
    private OrderBatchMapper batches;
    private MybatisConfiguration configuration;
    private HandoverReports reports;

    @BeforeEach
    void database() throws Exception {
        var source = new DriverManagerDataSource(
                "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        sql = new JdbcTemplate(source);
        IndustrySchema.create(source, "fnb_order_batch", "fnb_core_order_binding", "fnb_order_line",
                "fnb_kitchen_ticket", "fnb_kitchen_task", "fnb_kitchen_event", "fnb_operation_receipt");
        // 多行写的 V5 不在 IndustrySchema 认得的格式里
        sql.execute("ALTER TABLE fnb_order_batch ADD COLUMN IF NOT EXISTS stock_status VARCHAR(16)");
        sql.execute("ALTER TABLE fnb_order_batch ADD COLUMN IF NOT EXISTS stock_change_no BIGINT DEFAULT 0");
        sql.execute("ALTER TABLE fnb_order_batch ADD COLUMN IF NOT EXISTS stock_next_at DATETIME(3)");
        configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        for (Class<?> mapper : List.of(OrderBatchMapper.class, OrderLineMapper.class, OperationReceiptMapper.class))
            configuration.addMapper(mapper);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(configuration);
        var session = new SqlSessionTemplate(factory.getObject());
        batches = session.getMapper(OrderBatchMapper.class);
        var kitchen = mock(KitchenTaskService.class);
        when(kitchen.custodyReceipts(anyString(), anyString(), anyString()))
                .thenAnswer(call -> List.copyOf(handovers.get(call.<String>getArgument(2))));
        when(returns.cancelledMainQtys(any(), anyCollection())).thenReturn(List.of());
        when(returns.lossMainQtys(any(), anyCollection())).thenReturn(List.of());
        reports = new HandoverReports(batches, session.getMapper(OrderLineMapper.class), returns,
                session.getMapper(OperationReceiptMapper.class), json, () -> retail, () -> kitchen,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void limitAppliesAfterRemovingAlreadyReportedAndMissingHandovers() {
        batch("EMPTY", "PREPAY", "DINE_IN");
        batch("DONE", "PREPAY", "DINE_IN");
        handover("DONE", "H1", 8, "A", 1);
        report("DONE", "H1", "page");
        batch("DUE", "PREPAY", "DINE_IN");
        handover("DUE", "H2", 5, "A", 1);
        var budget = new FoodReadBudget(configuration);
        assertThat(batches.unreportedHandovers(utc(NOW.minus(Duration.ofDays(7))),
                utc(NOW.minus(Duration.ofMinutes(1))), 1)).extracting(FnbOrderBatch::getBatchNo)
                .containsExactly("DUE");
        budget.verify("handover after reported batch", 3);
    }

    @Test
    void theStaffRetryAlreadyReportedItSoItIsOnlyRecorded() {
        batch("B", "PREPAY", "DINE_IN");
        handover("B", "H1", 5, "A", 2);
        retail.done.put(id("B", "A"), new BigDecimal("2"));

        assertThat(reports.recover(50)).isEmpty();
        assertThat(retail.sent).isEmpty();
        assertThat(recorded("B")).containsExactly("H1");
        assertThat(due()).isEmpty();
    }

    /** 第一次没报成，第二次上的是另一道菜：两道都要报到 */
    @Test
    void aMissedHandoverOfAnotherDishIsReportedWithTheNextOne() {
        batch("B", "PREPAY", "DINE_IN");
        handover("B", "H1", 8, "A", 2);
        handover("B", "H2", 5, "C", 1);

        assertThat(report("B", "H2", "page").pending()).isFalse();
        assertThat(retail.done).containsOnly(Map.entry(id("B", "A"), new BigDecimal("2")),
                Map.entry(id("B", "C"), new BigDecimal("1")));
        assertThat(recorded("B")).containsExactlyInAnyOrder("H1", "H2");
    }

    @Test
    void quantitiesOfTheSameDishAreCumulative() {
        batch("B", "PREPAY", "DINE_IN");
        handover("B", "H1", 8, "A", 1);
        handover("B", "H2", 5, "A", 2);

        assertThat(reports.recover(50)).isEmpty();
        assertThat(retail.done).containsOnly(Map.entry(id("B", "A"), new BigDecimal("3")));
        assertThat(retail.sent).singleElement().satisfies(sent -> {
            assertThat(sent.actorNo()).as("用原来点「已上」的那位").isEqualTo("waiter");
            assertThat(sent.sourceOperationRef()).isEqualTo("H2");
        });
        reports.recover(50);
        assertThat(retail.sent).as("报成了就不再报").hasSize(1);
    }

    /** 上过之后退掉的，后付只报剩下的；先付照上过的报 */
    @Test
    void returnedDishesAreCappedOnlyForPostpay() {
        for (String mode : List.of("PREPAY", "POSTPAY")) {
            batch(mode, mode, "DINE_IN");
            handover(mode, "H-" + mode, 5, "A", 3);
        }
        when(returns.lossMainQtys(any(), anyCollection())).thenAnswer(call -> call.<Set<String>>getArgument(1).stream()
                .map(line -> new ReturnItemMapper.Cancelled(line, BigDecimal.ONE)).toList());

        assertThat(reports.recover(50)).isEmpty();
        assertThat(retail.done).containsOnly(Map.entry(id("PREPAY", "A"), new BigDecimal("3")),
                Map.entry(id("POSTPAY", "A"), new BigDecimal("2")));
    }

    @Test
    void oneFailureDoesNotStopTheOthersAndIsNamedAfterHalfAnHour() {
        batch("OLD", "PREPAY", "DINE_IN");
        handover("OLD", "H1", 31, "A", 1);
        batch("NEW", "PREPAY", "DINE_IN");
        handover("NEW", "H2", 29, "A", 1);
        batch("GOOD", "PREPAY", "DELIVERY");
        handover("GOOD", "H3", 5, "A", 1);
        retail.refused.addAll(Set.of("OS-OLD", "OS-NEW"));

        assertThat(reports.recover(50)).containsExactly("OLD");
        assertThat(recorded("GOOD")).containsExactly("H3");
        assertThat(due()).containsExactlyInAnyOrder("OLD", "NEW");

        retail.refused.clear();
        assertThat(reports.recover(50)).isEmpty();
        assertThat(due()).isEmpty();
    }

    /** 没报成就整单退款或取消的，零售不会再收：补报记一笔就了结；页面当场报的照旧被拒 */
    @Test
    void aMissedReportEndsOnceTheOrderIsRefundedOrCancelled() {
        for (String status : List.of("REFUNDED", "CANCELLED")) {
            batch(status, "PREPAY", "DINE_IN");
            handover(status, "H-" + status, 40, "A", 1);
            retail.orders.put("OS-" + status, status);
            retail.refused.add("OS-" + status);
            assertThatThrownBy(() -> report(status, "H-" + status, "page")).isInstanceOf(BizException.class);
            assertThat(recorded(status)).isEmpty();
        }

        assertThat(reports.recover(50)).isEmpty();
        assertThat(retail.sent).isEmpty();
        assertThat(recorded("REFUNDED")).containsExactly("H-REFUNDED");
        assertThat(recorded("CANCELLED")).containsExactly("H-CANCELLED");
        assertThat(due()).isEmpty();
    }

    /** 零售记下了命令、还没定：不算报成，下一轮用同一个键再问 */
    @Test
    void anUndecidedReportIsAskedAgainWithTheSameKey() {
        batch("B", "PREPAY", "DINE_IN");
        handover("B", "H1", 40, "A", 1);
        retail.undecided = true;
        assertThat(reports.recover(50)).containsExactly("B");
        assertThat(recorded("B")).isEmpty();

        retail.undecided = false;
        assertThat(reports.recover(50)).isEmpty();
        assertThat(retail.sent).as("没有再发一条命令").hasSize(1);
        assertThat(recorded("B")).containsExactly("H1");
    }

    @Test
    void thePageStillFailsWhenRetailRefuses() {
        batch("B", "PREPAY", "DINE_IN");
        handover("B", "H1", 0, "A", 1);
        retail.refused.add("OS-B");
        assertThatThrownBy(() -> report("B", "H1", "page")).isInstanceOf(BizException.class);
        assertThat(recorded("B")).isEmpty();
        assertThat(reports.recover(50)).isEmpty();
        assertThat(retail.queries).as("刚交接的先不补").isEqualTo(1);
    }

    /** 外带在核码时才报；库存由餐饮自己占的另有补做；没有零售订单的、太早的都不扫 */
    @Test
    void onlyBatchesThatReportOnServingAreScanned() {
        for (String number : List.of("PICKUP", "STOCK", "UNBOUND", "EARLY", "DUE")) {
            batch(number, "PREPAY", "PICKUP".equals(number) ? "PICKUP" : "DINE_IN");
            handover(number, "H-" + number, 5, "A", 1);
        }
        sql.update("UPDATE fnb_order_batch SET stock_status='ACCEPTED' WHERE batch_no='STOCK'");
        sql.update("DELETE FROM fnb_core_order_binding WHERE batch_no='UNBOUND'");
        sql.update("UPDATE fnb_order_batch SET accepted_at=? WHERE batch_no='EARLY'",
                utc(NOW.minus(Duration.ofDays(8))));
        assertThat(due()).containsExactly("DUE");
    }

    /** 外卖平台的单、菜都不占库存：不用报零售，看过一次就不再扫 */
    @Test
    void aBatchThatNeverReportsIsLookedAtOnce() {
        batch("B", "CHANNEL", "DELIVERY");
        handover("B", "H1", 40, "A", 1);
        assertThat(reports.recover(50)).isEmpty();
        assertThat(retail.queries).isZero();
        assertThat(due()).isEmpty();
    }

    /** 一直报不进去的比一轮的名额还多，后面的也轮得到 */
    @Test
    void stuckBatchesDoNotHoldTheWholeRound() {
        for (int i = 0; i < 3; i++) {
            batch("B" + i, "PREPAY", "DINE_IN");
            handover("B" + i, "H" + i, 40, "A", 1);
        }
        retail.refused.addAll(Set.of("OS-B0", "OS-B1", "OS-B2"));
        var tried = new HashSet<String>();
        for (int round = 0; round < 3; round++) {
            var at = Clock.fixed(NOW.plus(Duration.ofMinutes(2L * round)), ZoneOffset.UTC);
            var kitchen = mock(KitchenTaskService.class);
            when(kitchen.custodyReceipts(anyString(), anyString(), anyString()))
                    .thenAnswer(call -> List.copyOf(handovers.get(call.<String>getArgument(2))));
            tried.addAll(new HandoverReports(batches, null, returns, null, json, () -> null, () -> kitchen, at)
                    .recover(1));
        }
        assertThat(tried).containsExactlyInAnyOrder("B0", "B1", "B2");
    }

    private HandoverReports.Reported report(String batchNo, String operationNo, String key) {
        var batch = new FnbOrderBatch();
        batch.setEntityNo("E");
        batch.setStoreNo("S");
        batch.setBatchNo(batchNo);
        batch.setPayMode("PREPAY");
        batch.setFulfillment("DINE_IN");
        batch.setCartNo("CART");
        batch.setCartVersion(1L);
        batch.setFrozenRequest("{}");
        return reports.report(batch, handovers.get(batchNo), operationNo, "waiter", key);
    }

    private List<String> due() {
        return batches.unreportedHandovers(utc(NOW.minus(Duration.ofDays(7))), utc(NOW.minus(Duration.ofMinutes(1))),
                100).stream().map(FnbOrderBatch::getBatchNo).toList();
    }

    private List<String> recorded(String batchNo) {
        return sql.queryForList("SELECT request_no FROM fnb_operation_receipt WHERE object_type='ORDER_BATCH'"
                + " AND object_no=? AND action='HANDOVER_REPORTED'", String.class, batchNo);
    }

    /** 两道菜 A、C，各点 3 份 */
    private void batch(String number, String payMode, String fulfillment) {
        handovers.put(number, new ArrayList<>());
        insert("fnb_order_batch", Map.of("batch_no", number, "pay_mode", payMode, "fulfillment", fulfillment,
                "status", "ACCEPTED", "accepted_at", utc(NOW.minus(Duration.ofHours(1))), "cart_no", "CART",
                "cart_version", 1, "frozen_request", "{}"));
        insert("fnb_core_order_binding", Map.of("binding_no", "BD-" + number, "batch_no", number, "status", "BOUND",
                "payment_root_no", "ROOT-" + number, "store_order_no", "OS-" + number));
        insert("fnb_kitchen_ticket", Map.of("ticket_no", "T-" + number, "batch_no", number, "kind", "MAKE",
                "status", "QUEUED", "entity_no", "E", "store_no", "S"));
        for (String dish : List.of("A", "C")) {
            insert("fnb_order_line", Map.of("food_line_no", number + "-" + dish, "batch_no", number, "qty", 3));
            insert("fnb_kitchen_task", Map.of("task_no", "K-" + number + dish, "ticket_no", "T-" + number,
                    "food_line_no", number + "-" + dish, "qty", 3));
        }
    }

    private void handover(String batchNo, String operationNo, long minutesAgo, String dish, int qty) {
        var at = NOW.minus(Duration.ofMinutes(minutesAgo));
        String line = batchNo + "-" + dish;
        var receipt = new CustodyReceiptVO(operationNo, "E", "S", batchNo, "ROOT-" + batchNo, "OS-" + batchNo,
                "BD-" + batchNo, 0L, 0L, "hash", "CUSTODY_HANDOVER", "DINE_IN",
                List.of(new HandoverLine(line, new BigDecimal(qty))),
                List.of(new CustodySourceLine(line, "SRC", List.of(new CoreLineScope("AL", id(batchNo, dish), dish,
                        new BigDecimal("3"), "EA", "core", 0L)), List.of())),
                null, null, "waiter", at.toString(), false, true);
        handovers.get(batchNo).add(receipt);
        insert("fnb_kitchen_event", Map.of("event_no", "EV-" + operationNo, "task_no", "K-" + batchNo + dish,
                "event_type", "CUSTODY_HANDOVER", "qty", qty, "custody_snapshot", json.writeValueAsString(receipt),
                "created_at", utc(at)));
    }

    private static long id(String batchNo, String dish) {
        return (batchNo + dish).hashCode();
    }

    private static LocalDateTime utc(Instant at) {
        return LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }

    /** 没给值的必填列填个占位 */
    private void insert(String table, Map<String, Object> given) {
        var values = new LinkedHashMap<String, Object>(given);
        for (var column : sql.queryForList("SELECT column_name, data_type FROM information_schema.columns"
                + " WHERE LOWER(table_name)=? AND is_nullable='NO' AND column_default IS NULL AND is_identity='NO'",
                table)) {
            String name = column.get("COLUMN_NAME").toString().toLowerCase();
            String type = column.get("DATA_TYPE").toString();
            values.putIfAbsent(name, switch (name) {
                case "entity_no" -> "E";
                case "store_no" -> "S";
                case "deleted" -> 0;
                default -> type.startsWith("CHARACTER") ? UUID.randomUUID().toString().substring(0, 8)
                        : type.startsWith("TIMESTAMP") || type.startsWith("DATE") ? utc(NOW) : 1;
            });
        }
        sql.update("INSERT INTO " + table + " (" + String.join(",", values.keySet()) + ") VALUES ("
                + "?,".repeat(values.size() - 1) + "?)", values.values().toArray());
    }

    /** 按累计数记，少于已记的拒绝 */
    private static final class Retail implements IndustryFulfillmentPort {
        final Map<Long, BigDecimal> done = new HashMap<>();
        final List<Fulfill> sent = new ArrayList<>();
        final Set<String> refused = new HashSet<>();
        final Map<String, Fulfill> commands = new HashMap<>();
        /** 单到了哪一步；没写的还在等履约 */
        final Map<String, String> orders = new HashMap<>();
        boolean undecided;
        int queries;

        @Override
        public Receipt fulfill(Fulfill command, String key) {
            if (refused.contains(command.reference().subOrderNo())) throw BizException.of(ErrorCode.CONFLICT);
            sent.add(command);
            commands.put(key, command);
            for (var line : command.lines()) {
                if (line.cumulativeQty().compareTo(done.getOrDefault(line.orderItemId(), BigDecimal.ZERO)) < 0)
                    throw BizException.of(ErrorCode.CONFLICT);
                done.put(line.orderItemId(), line.cumulativeQty());
            }
            return receipt(command.reference(), "F1");
        }

        @Override
        public Receipt verifyPickup(VerifyPickup command, String key) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Receipt query(Reference reference, String actor, String key) {
            queries++;
            return receipt(reference, commands.containsKey(key) ? "F1" : null);
        }

        private Receipt receipt(Reference reference, String number) {
            return new Receipt(number, reference, number == null ? "NOT_STARTED" : "PARTIAL",
                    orders.getOrDefault(reference.subOrderNo(), "WAIT_FULFILL"), false,
                    number == null || undecided, null, null, 2, 1, done.entrySet().stream()
                            .map(e -> new FulfilledLine(e.getKey(), "C", e.getValue(), "EA")).toList());
        }
    }
}
