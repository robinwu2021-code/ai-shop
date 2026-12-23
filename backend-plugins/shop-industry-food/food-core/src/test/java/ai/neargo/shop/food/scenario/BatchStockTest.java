package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.food.dto.BusinessReturnApprovalContracts.ApproveReq;
import ai.neargo.shop.food.dto.BusinessReturnApprovalContracts.ReplacementReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ComponentSource;
import ai.neargo.shop.food.dto.KitchenContracts.CustodyReceiptVO;
import ai.neargo.shop.food.dto.KitchenContracts.HandoverLine;
import ai.neargo.shop.food.entity.FnbCoreOrderBinding;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbOrderLine;
import ai.neargo.shop.food.entity.FnbReturn;
import ai.neargo.shop.food.entity.FnbReturnAmendment;
import ai.neargo.shop.food.entity.FnbReturnItem;
import ai.neargo.shop.food.mapper.FoodMappers.CheckCartMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CoreOrderBindingMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnMapper;
import ai.neargo.shop.food.mapper.FoodReturnAmendmentMapper;
import ai.neargo.shop.food.service.KitchenTaskService;
import ai.neargo.shop.food.service.impl.BusinessReturnApprovalServiceImpl;
import ai.neargo.shop.food.service.support.BatchStock;
import ai.neargo.shop.food.service.support.KitchenStops;
import ai.neargo.shop.food.service.support.ReturnRefundRecords;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanFacts;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Branch;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Leaf;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Plan;
import ai.neargo.shop.spi.inventory.InventoryReservationPort.Scope;
import ai.neargo.shop.spi.trade.IndustryAmendmentSourcePort;
import ai.neargo.shop.spi.trade.IndustryOrderAmendmentPort;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** 不建零售单的批次：上菜出库、退菜放回与补做（TDD-餐饮后付不建零售单-C方案 §3.1、§3.2）。占用与撤回见 {@link DiningOrderServiceTest}。 */
class BatchStockTest extends FoodWriteGuardFixture {
    private static final String BEER = "a".repeat(64), RICE = "b".repeat(64);

    /** 可以往后拨的时钟 */
    private static final class Time extends Clock {
        Instant now = Instant.parse("2026-12-23T04:00:00Z");
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
        void later() { now = now.plus(Duration.ofMinutes(3)); }
    }

    private record Context(JdbcTemplate db, FakeDemandPlans inventory, BatchStock stock,
            BusinessReturnApprovalServiceImpl approvals, List<CustodyReceiptVO> custody, Time time,
            TransactionTemplate tx, ObjectMapper json, FnbOrderBatch batch) {
        /** 上菜：交接记录和库存变动次数一起提交 */
        void serve(String line, String qty) {
            tx.executeWithoutResult(status -> {
                custody.add(receipt(line, qty));
                stock.changed(batch);
            });
        }

        LocalDateTime due() {
            return db.queryForObject("SELECT stock_next_at FROM fnb_order_batch WHERE batch_no='B'",
                    LocalDateTime.class);
        }

        BatchStock.Report recover() {
            time.later();
            return stock.recover(10);
        }
    }

    /** 一批两道菜：啤酒 3 瓶（成品），炒饭 2 份（每份用米 0.5） */
    private void run(Consumer<Context> test) {
        runner().run(context -> {
            var db = prepare(context).sql();
            var sql = context.getBean(SqlSessionTemplate.class);
            for (var type : List.of(OrderBatchMapper.class, OrderLineMapper.class, ReturnMapper.class,
                    ReturnItemMapper.class, FoodReturnAmendmentMapper.class, CoreOrderBindingMapper.class))
                if (!sql.getConfiguration().hasMapper(type)) sql.getConfiguration().addMapper(type);
            for (var type : List.of(FnbOrderBatch.class, FnbOrderLine.class, FnbReturn.class, FnbReturnItem.class,
                    FnbReturnAmendment.class, FnbCoreOrderBinding.class)) PaidReturnRefundTest.create(db, type);
            var json = new ObjectMapper();
            var inventory = new FakeDemandPlans();
            var custody = new ArrayList<CustodyReceiptVO>();
            var kitchen = mock(KitchenTaskService.class);
            when(kitchen.custodyReceipts("E", "S", "B")).thenAnswer(call -> List.copyOf(custody));
            var manager = context.getBean(PlatformTransactionManager.class);
            var time = new Time();
            var returns = sql.getMapper(ReturnMapper.class);
            var intents = sql.getMapper(FoodReturnAmendmentMapper.class);
            var batches = sql.getMapper(OrderBatchMapper.class);
            var stock = new BatchStock(batches, sql.getMapper(OrderLineMapper.class), returns,
                    new KitchenStops(returns, sql.getMapper(ReturnItemMapper.class),
                            new ReturnRefundRecords(intents, json), json),
                    () -> kitchen, () -> null, () -> inventory, json, time);
            var approvals = new BusinessReturnApprovalServiceImpl(intents, returns, batches,
                    sql.getMapper(CoreOrderBindingMapper.class), mock(CheckCartMapper.class),
                    mock(IndustryAmendmentSourcePort.class), noOwner(), json, manager);
            approvals.batchStock(stock);
            inventory.plan = plan();
            inventory.status = "ACCEPTED_UNPAID";
            batch(db, "B", "C1", json.writeValueAsString(Map.of("inventoryPlan", inventory.plan, "facts",
                    Map.of("payload", Map.of("units", List.of(Map.of("sourceLineNo", "S1", "componentRef", BEER),
                            Map.of("sourceLineNo", "S2", "componentRef", RICE)))))));
            db.update("UPDATE fnb_order_batch SET stock_status='ACCEPTED'");
            db.update("INSERT INTO fnb_order_line(entity_no,food_line_no,batch_no,source_line_ref,qty) VALUES"
                    + "('E','L1','B','S1',3),('E','L2','B','S2',2)");
            var batch = new FnbOrderBatch();
            batch.setEntityNo("E");
            batch.setStoreNo("S");
            batch.setBatchNo("B");
            test.accept(new Context(db, inventory, stock, approvals, custody, time, new TransactionTemplate(manager),
                    json, batch));
        });
    }

    @Test
    void servingInTwoRoundsIssuesTheRunningTotalOnce() {
        run(c -> {
            c.serve("L1", "1");
            assertThat(c.due()).isNotNull();
            assertThat(c.stock().sync(c.batch())).isTrue();
            assertThat(c.inventory().issued("beer")).isEqualByComparingTo("1");
            assertThat(c.due()).isNull();

            c.serve("L1", "2");
            c.serve("L2", "2");
            assertThat(c.stock().sync(c.batch())).isTrue();
            assertThat(c.stock().sync(c.batch())).as("重复提交不多出").isTrue();
            assertThat(c.inventory().issued("beer")).isEqualByComparingTo("3");
            assertThat(c.inventory().issued).as("配方原料开工时已经扣了").containsOnlyKeys("beer");
        });
    }

    @Test
    void servingWhileInventoryIsDownIsIssuedByRecovery() {
        run(c -> {
            c.inventory().down = true;
            c.serve("L1", "1");
            assertThat(c.stock().sync(c.batch())).isFalse();
            assertThat(c.stock().recover(10)).as("还没到时间").isEqualTo(new BatchStock.Report(0, 0));
            assertThat(c.recover()).isEqualTo(new BatchStock.Report(0, 1));
            c.inventory().down = false;
            assertThat(c.recover()).isEqualTo(new BatchStock.Report(1, 0));
            assertThat(c.inventory().issued("beer")).isEqualByComparingTo("1");
            assertThat(c.recover()).as("做完就不再扫到").isEqualTo(new BatchStock.Report(0, 0));
        });
    }

    /** 补做读完旧的累计、还没收尾时，又上了一道菜：不能把那道菜的补做清掉 */
    @Test
    void recoveryNeverClearsAServingItDidNotSee() {
        run(c -> {
            c.serve("L1", "1");
            var kitchen = mock(KitchenTaskService.class);
            when(kitchen.custodyReceipts(any(), any(), any())).thenAnswer(call -> {
                var seen = List.copyOf(c.custody());
                c.serve("L1", "1");
                return seen;
            });
            racing(c, kitchen).sync(c.batch());
            assertThat(c.inventory().issued("beer")).isEqualByComparingTo("1");
            assertThat(c.due()).as("第二次上菜后进程就断了，也要有人补").isNotNull();
            assertThat(c.recover().completed()).isEqualTo(1);
            assertThat(c.inventory().issued("beer")).isEqualByComparingTo("2");
        });
    }

    /** 恢复任务抢在上菜的事务提交前跑：看不到这次上菜，也不能把它的补做清掉 */
    @Test
    void recoveryRunningBeforeTheServingCommitsLeavesItsWorkDue() {
        run(c -> {
            // 上一次上菜留下的补做还在，这次上菜的事务还没提交
            c.serve("L1", "1");
            c.time().later();
            c.tx().executeWithoutResult(status -> {
                c.stock().changed(c.batch());
                var other = new Thread(() -> {
                    try {
                        c.stock().recover(10);
                    } catch (RuntimeException rowLocked) {
                        // 这一行正被上菜锁着，领不到
                    }
                });
                other.start();
                try {
                    other.join();
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
                c.custody().add(receipt("L1", "1"));
            });
            assertThat(c.due()).isNotNull();
            assertThat(c.recover().completed()).isEqualTo(1);
            assertThat(c.inventory().issued("beer")).isEqualByComparingTo("2");
        });
    }

    @Test
    void approvedReturnPutsBackOnlyWhatWasNotMade() {
        run(c -> {
            returned(c, "R1", "L1", BEER, "1", "CANCEL");
            returned(c, "R2", "L2", RICE, "1", "CANCEL");
            returned(c, "R3", "L1", BEER, "1", "LOSS");
            for (String number : List.of("R1", "R2", "R3")) approve(c, number);
            assertThat(c.inventory().released("beer")).isEqualByComparingTo("1");
            assertThat(c.inventory().released("rice")).as("米按份数放回").isEqualByComparingTo("0.5");
            assertThat(c.due()).isNull();
            // 退掉的不再出库
            c.serve("L1", "2");
            c.stock().sync(c.batch());
            assertThat(c.inventory().issued("beer")).isEqualByComparingTo("2");
        });
    }

    /** 核准提交后马上断电：核准前记的那一次还在，补做能放回 */
    @Test
    void returnApprovedJustBeforeACrashIsReleasedByRecovery() {
        run(c -> {
            returned(c, "R1", "L1", BEER, "1", "CANCEL");
            c.inventory().down = true;
            var crashing = crashAfterApproval(c);
            assertThatThrownBy(() -> approve(crashing, "R1", c)).hasMessage("crash");
            assertThat(c.db().queryForObject("SELECT status FROM fnb_return", String.class)).isEqualTo("APPROVED");
            assertThat(c.inventory().released).isEmpty();
            c.inventory().down = false;
            assertThat(c.recover().completed()).isEqualTo(1);
            assertThat(c.inventory().released("beer")).isEqualByComparingTo("1");
        });
    }

    /** 核准前记的那一次被恢复任务先做掉：还有核准到一半的退菜，不能清 */
    @Test
    void recoveryKeepsTheBatchDueWhileAReturnIsStillBeingApproved() {
        run(c -> {
            returned(c, "R1", "L1", BEER, "1", "CANCEL");
            c.db().update("UPDATE fnb_return SET status='APPROVAL_PENDING'");
            c.stock().changed(c.batch());
            assertThat(c.recover().completed()).isEqualTo(1);
            assertThat(c.inventory().released).as("还没核准，不放").isEmpty();
            assertThat(c.due()).isNotNull();
            c.db().update("UPDATE fnb_return SET status='APPROVED'");
            c.recover();
            assertThat(c.inventory().released("beer")).isEqualByComparingTo("1");
            assertThat(c.due()).isNull();
        });
    }

    /** 由零售占库存的批次什么都不做 */
    @Test
    void batchHeldByRetailIsLeftAlone() {
        run(c -> {
            c.db().update("UPDATE fnb_order_batch SET stock_status=NULL");
            c.serve("L1", "1");
            assertThat(c.stock().sync(c.batch())).isTrue();
            assertThat(c.due()).isNull();
            assertThat(c.inventory().calls).isEmpty();
        });
    }

    /** 换菜：新的一批也没有零售单，退菜单上只记批次号；换到别桌仍然拒绝 */
    @Test
    void replacementBatchWithoutARetailOrderIsRecordedByItsBatchNumber() {
        run(c -> {
            returned(c, "R1", "L1", BEER, "1", "CANCEL");
            var approved = approve(c, "R1");
            batch(c.db(), "B2", "C1", "{}");
            batch(c.db(), "B3", "C2", "{}");
            assertThatThrownBy(() -> c.approvals().linkReplacement("E", "S", "BOSS", "R1",
                    new ReplacementReq(approved.version(), "B3", "换菜"), "k3"));
            var linked = c.approvals().linkReplacement("E", "S", "BOSS", "R1",
                    new ReplacementReq(approved.version(), "B2", "换菜"), "k2");
            assertThat(linked.replacementBatchNo()).isEqualTo("B2");
            assertThat(linked.replacementOrderNo()).isNull();
        });
    }

    private static BatchStock racing(Context c, KitchenTaskService kitchen) {
        try {
            var copy = new Object[9];
            var fields = List.of("batches", "lines", "returns", "stops", "kitchen", "plans", "inventory", "json",
                    "clock");
            for (int i = 0; i < fields.size(); i++) {
                var field = BatchStock.class.getDeclaredField(fields.get(i));
                field.setAccessible(true);
                copy[i] = field.get(c.stock());
            }
            copy[4] = (java.util.function.Supplier<KitchenTaskService>) () -> kitchen;
            return (BatchStock) BatchStock.class.getConstructors()[0].newInstance(copy);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static BusinessReturnApprovalServiceImpl crashAfterApproval(Context c) {
        var stock = org.mockito.Mockito.spy(c.stock());
        org.mockito.Mockito.doCallRealMethod().doThrow(new IllegalStateException("crash")).when(stock).changed(any());
        c.approvals().batchStock(stock);
        return c.approvals();
    }

    private static ai.neargo.shop.food.dto.BusinessReturnApprovalContracts.ApprovalVO approve(Context c, String number) {
        return approve(c.approvals(), number, c);
    }

    private static ai.neargo.shop.food.dto.BusinessReturnApprovalContracts.ApprovalVO approve(
            BusinessReturnApprovalServiceImpl approvals, String number, Context c) {
        return approvals.approve("E", "S", "BOSS", number, new ApproveReq(0L, "同意", null), "approve-" + number);
    }

    private static void returned(Context c, String number, String line, String component, String qty, String made) {
        var original = "L1".equals(line) ? "3" : "2";
        var frozen = c.json().readTree(c.json().writeValueAsString(Map.of("kind", BusinessReturnContracts.KIND,
                "schema", 1, "entityNo", "E", "storeNo", "S", "batchNo", "B", "actorNo", "CLERK", "reason", "太咸",
                "sourceHash", "d".repeat(64), "items", List.of(Map.of("foodLineNo", line, "sourceLineRef", "S",
                        "qty", new BigDecimal(qty), "originalQty", new BigDecimal(original), "lineVersion", 0,
                        "components", List.of(new ComponentSource(component, "MAIN", null, null,
                                new BigDecimal(original), "EA", null, null, null, null)))))));
        c.db().update("INSERT INTO fnb_return(entity_no,store_no,return_no,batch_no,request_key,financial_status,"
                + "kitchen_status,status,reason,created_by,request_snapshot) VALUES('E','S',?,'B',?,'NOT_REQUESTED','HANDLED',"
                + "'BUSINESS_REQUESTED','太咸','CLERK',?)", number, number, frozen.toString());
        c.db().update("INSERT INTO fnb_return_item(entity_no,return_no,food_line_no,qty,kitchen_disposition)"
                + " VALUES('E',?,?,?,?)", number, line, new BigDecimal(qty), made);
    }

    private static void batch(JdbcTemplate db, String number, String check, String frozen) {
        db.update("INSERT INTO fnb_order_batch(entity_no,store_no,batch_no,check_no,cart_no,status,pay_mode,"
                + "fulfillment,accepted_at,frozen_request) VALUES('E','S',?,?,?,'ACCEPTED','POSTPAY','DINE_IN',"
                + "'2026-12-23 03:00:00',?)", number, check, "CART" + number, frozen);
    }

    private static CustodyReceiptVO receipt(String line, String qty) {
        return new CustodyReceiptVO("OP", "E", "S", "B", null, null, null, null, 0L, null, "CUSTODY_HANDOVER",
                "DINE_IN", List.of(new HandoverLine(line, new BigDecimal(qty))), List.of(), null, null, "CLERK",
                "2026-12-23T04:00:00Z", false, false);
    }

    static Plan plan() {
        var scope = new Scope("MAIN", "E", "B");
        String hash = "f".repeat(64);
        var branches = List.of(
                new Branch(BEER, "B", "S", "FINISHED_SKU", new BigDecimal("3"), "EA",
                        List.of(new Leaf("beer", "SKU1", new BigDecimal("3"), "EA", hash))),
                new Branch(RICE, "B", "S", "RECIPE_MATERIAL", new BigDecimal("2"), "EA",
                        List.of(new Leaf("rice", "ITEM1", new BigDecimal("1"), "KG", hash)), "REV1"));
        return new Plan(scope, "B", InventoryDemandPlanFacts.hash(new Plan(scope, "B", null, branches)), branches);
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<IndustryOrderAmendmentPort> noOwner() {
        return mock(ObjectProvider.class);
    }
}
