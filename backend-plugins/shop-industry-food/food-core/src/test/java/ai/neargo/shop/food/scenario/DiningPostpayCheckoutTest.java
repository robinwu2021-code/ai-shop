package ai.neargo.shop.food.scenario;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.food.service.support.TableOccupancyOperations;
import ai.neargo.shop.food.service.CheckCartService;
import ai.neargo.shop.food.service.DiningSessionService;
import ai.neargo.shop.food.service.impl.CheckRegroupServiceImpl;
import ai.neargo.shop.food.dto.CheckRegroupContracts;
import ai.neargo.shop.food.mapper.FoodIndustryOperationsMapper;
import ai.neargo.shop.food.service.impl.CheckCollaborationServiceImpl;
import ai.neargo.shop.food.dto.CheckCollaborationContracts.MoveReq;
import ai.neargo.shop.food.dto.CheckCollaborationContracts.LineMoveReq;
import ai.neargo.shop.food.dto.CheckCollaborationContracts.CheckVersion;
import ai.neargo.shop.food.service.support.LinePortions;
import ai.neargo.shop.food.service.support.GiftCosts;
import ai.neargo.shop.food.service.impl.CheckGiftServiceImpl;
import ai.neargo.shop.food.service.impl.CheckBusinessGuardServiceImpl;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLinePortionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.LineGiftMapper;
import ai.neargo.shop.food.mapper.FoodBusinessOperationsMapper;
import ai.neargo.shop.food.entity.FnbOrderLinePortion;
import ai.neargo.shop.food.entity.FnbLineGift;
import ai.neargo.shop.food.dto.CheckGiftContracts.RevokeReq;
import ai.neargo.shop.food.dto.CheckGiftContracts.GiftResultVO;
import ai.neargo.shop.food.dto.CheckGiftContracts.GiftReq;
import ai.neargo.shop.food.dto.CheckGiftContracts;
import ai.neargo.shop.spi.merchant.ManagerGrantPort;
import ai.neargo.shop.spi.trade.IndustryFulfillmentPort;
import ai.neargo.shop.food.service.support.ManualDiscounts;
import ai.neargo.shop.food.service.support.PickupReceipts;
import ai.neargo.shop.food.service.impl.UnpaidPickupServiceImpl;
import ai.neargo.shop.food.service.impl.DiningPickupVerificationServiceImpl;
import ai.neargo.shop.food.service.KitchenTaskService;
import ai.neargo.shop.food.dto.KitchenContracts.EventVO;
import ai.neargo.shop.food.dto.KitchenContracts.TaskVO;
import ai.neargo.shop.food.dto.DiningPickupContracts.VerifyPickupReq;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.DiningCheckoutBenefit;
import ai.neargo.shop.food.dto.DiningCheckoutConfirm;
import ai.neargo.shop.food.dto.DiningCheckoutQuoteVO;
import ai.neargo.shop.food.dto.DiningManualDiscount;
import ai.neargo.shop.food.dto.TableBillVO;
import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.entity.FnbOrderComponent;
import ai.neargo.shop.food.entity.FnbReturn;
import ai.neargo.shop.food.entity.FnbReturnItem;
import ai.neargo.shop.food.entity.FnbSettlement;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CoreOrderBindingMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderComponentMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOccupancyMapper;
import ai.neargo.shop.food.port.OfflineTableBillPortImpl;
import ai.neargo.shop.food.service.impl.DiningTenderServiceImpl;
import ai.neargo.shop.food.service.support.CheckSettlementState;
import ai.neargo.shop.food.service.support.DiningPostpayCheckout;
import ai.neargo.shop.food.spi.DiningSettlementChanged;
import ai.neargo.shop.spi.food.CheckChanged;
import ai.neargo.shop.food.port.IndustryBatchCollectionPortImpl;
import ai.neargo.shop.food.service.support.UnbilledBatchReceivable;
import ai.neargo.shop.spi.trade.IndustryBatchCollectionPort;
import ai.neargo.shop.spi.trade.IndustryBatchCollectionPort.Batch;
import ai.neargo.shop.spi.trade.IndustryBatchCollectionPort.Share;
import ai.neargo.shop.spi.trade.IndustryBatchCollectionPort.Status;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.PricingFeeFacts.Method;
import ai.neargo.shop.spi.trade.PricingFeeFacts.Kind;
import ai.neargo.shop.spi.trade.IndustryTableFeePort;
import ai.neargo.shop.food.service.support.TableFees;
import ai.neargo.shop.food.mapper.FoodMappers.FeeSourceBindingMapper;
import ai.neargo.shop.common.pricing.TaxClass;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Discount;
import ai.neargo.shop.spi.trade.OfflineTableBillPort.PaidTable;
import ai.neargo.shop.spi.trade.PricingCheckoutPort;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.TimeZone;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.h2.util.DateTimeUtils;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.stubbing.Answer;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/**
 * 订单改造 V2：后付一桌结帐。真实的批次、绑定、菜行、账单、结帐单行（H2）；核心的批次单读取与门店订单是假的。
 */
class DiningPostpayCheckoutTest extends FoodWriteGuardFixture {
    private record Context(DiningPostpayCheckout service, IndustryStoreOrderPort storeOrders, Fixture f,
            SettlementMapper settlements, Map<String, String> orderStatus, AtomicBoolean failCreate, OfflineTableBillPortImpl offline,
            CheckMapper checks, SqlSessionTemplate sql, IndustryOrderPort roots) { }

    private void run(Consumer<Context> test) {
        runner().run(context -> {
            var f = prepare(context);
            String common = "id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_no VARCHAR(32) DEFAULT 'MAIN',entity_no VARCHAR(32),"
                    + "created_at DATETIME(3),created_by VARCHAR(32),updated_at DATETIME(3),updated_by VARCHAR(32),"
                    + "version BIGINT DEFAULT 0,deleted INT DEFAULT 0,";
            f.sql().execute("CREATE TABLE fnb_order_batch (" + common + "batch_no VARCHAR(32),store_no VARCHAR(32),check_no VARCHAR(32),"
                    + "table_no VARCHAR(32),request_key VARCHAR(64),request_hash VARCHAR(64),source VARCHAR(32),buyer_no VARCHAR(32),party_no VARCHAR(32),operator_no VARCHAR(32),"
                    + "status VARCHAR(24),frozen_request TEXT,accepted_at DATETIME(3),cart_no VARCHAR(32),cart_version BIGINT,quote_ref VARCHAR(32),"
                    + "quote_hash VARCHAR(64),business_date DATE,policy_no VARCHAR(32),fulfillment VARCHAR(32),pay_mode VARCHAR(16),"
                    + "scheduled_at DATETIME(3),actor_realm VARCHAR(32),payer_ref VARCHAR(32),quota_claim_refs TEXT,next_recovery_at DATETIME(3),"
                    + "stock_status VARCHAR(16),stock_change_no BIGINT DEFAULT 0,stock_next_at DATETIME(3))");
            f.sql().execute("CREATE TABLE fnb_core_order_binding (" + common + "binding_no VARCHAR(32),batch_no VARCHAR(32),payment_root_no VARCHAR(32),"
                    + "store_order_no VARCHAR(32) UNIQUE,status VARCHAR(24))");
            f.sql().execute("CREATE TABLE fnb_order_line (" + common + "food_line_no VARCHAR(32),batch_no VARCHAR(32),goods_no VARCHAR(32),"
                    + "sku_no VARCHAR(32),qty DECIMAL(12,3),seat_no VARCHAR(32),course_no VARCHAR(32),selection_version BIGINT,"
                    + "unit_amount BIGINT,receivable_amount BIGINT,currency CHAR(3),display_snapshot TEXT,source_line_ref VARCHAR(64),config_revision_nos TEXT,unit VARCHAR(16))");
            f.sql().execute("CREATE TABLE fnb_check (" + common + "check_no VARCHAR(32),store_no VARCHAR(32),business_date DATE,"
                    + "policy_no VARCHAR(32),party_size INT,pay_mode VARCHAR(16),status VARCHAR(24),opened_at DATETIME(3),"
                    + "closed_at DATETIME(3),service_employee_no VARCHAR(32),service_state VARCHAR(24),current_settlement_no VARCHAR(64))");
            f.sql().execute("CREATE TABLE fnb_check_batch_membership (" + common + "check_no VARCHAR(32),batch_no VARCHAR(32),"
                    + "detached_at DATETIME(3))");
            f.sql().execute("CREATE TABLE fnb_check_line_membership (" + common + "store_no VARCHAR(32) DEFAULT 'A',check_no VARCHAR(32),batch_no VARCHAR(32),"
                    + "active_line_no VARCHAR(32))");
            f.sql().execute("CREATE TABLE fnb_settlement (" + common + "settlement_no VARCHAR(32) UNIQUE,store_no VARCHAR(32),currency CHAR(3),"
                    + "status VARCHAR(24),scope_hash CHAR(64) NOT NULL,quote_ref VARCHAR(64) NOT NULL,due_amount BIGINT NOT NULL,"
                    + "core_cashier_ref VARCHAR(64),expires_at DATETIME(3) NOT NULL,request_key VARCHAR(64),request_hash CHAR(64),"
                    + "request_snapshot TEXT,buyer_no VARCHAR(32),next_recovery_at DATETIME(3),UNIQUE(entity_no,store_no,request_key))");
            f.sql().execute("CREATE TABLE fnb_settlement_item (" + common + "scope_no VARCHAR(32) UNIQUE,settlement_no VARCHAR(32),"
                    + "check_no VARCHAR(32),payment_root_no VARCHAR(32) NOT NULL,store_order_no VARCHAR(32) NOT NULL,"
                    + "allocation_ref VARCHAR(64),due_amount BIGINT NOT NULL,core_version VARCHAR(64) NOT NULL,scope_key VARCHAR(128) NOT NULL,"
                    + "UNIQUE(settlement_no,scope_key))");
            PortionTable.create(f.sql());
            f.sql().execute("CREATE TABLE fnb_table (" + common + "table_no VARCHAR(32),store_no VARCHAR(32),area_no VARCHAR(32),"
                    + "code VARCHAR(32),name VARCHAR(64),capacity INT,sort_no INT,resource_no VARCHAR(32),status VARCHAR(16),"
                    + "turnover_state VARCHAR(10),UNIQUE(store_no,code))");
            f.sql().execute("CREATE TABLE fnb_table_occupancy (" + common + "occupancy_no VARCHAR(32),table_no VARCHAR(32),"
                    + "check_no VARCHAR(32),seats INT,started_at DATETIME(3),ended_at DATETIME(3),resource_claim_no VARCHAR(32),"
                    + "sharing_mode VARCHAR(16),source_kind VARCHAR(16),source_no VARCHAR(32),end_reason VARCHAR(24))");
            f.sql().update("INSERT INTO fnb_table(entity_no,table_no,store_no,code,status) VALUES('E','T1','A','5','ACTIVE')");
            occupy(f, "T1", "C1", SEATED);
            f.sql().update("INSERT INTO fnb_check(entity_no,check_no,store_no,status,pay_mode) VALUES('E','C1','A','OPEN','POSTPAY')");
            // B1：两道菜 3000；B2：退后应收 1500（一道 1800、一道全退，差 300 记整单优惠）；B3 已单独付清；C2 是别桌
            batch(f, "B1", "C1", "ACCEPTED", "O1", "S1");
            batch(f, "B2", "C1", "ACCEPTED", "O2", "S2");
            batch(f, "B3", "C1", "ACCEPTED", "O3", "S3");
            batch(f, "B9", "C2", "ACCEPTED", "O9", "S9");
            line(f, "B1", "L1", "SKU1");
            line(f, "B1", "L2", "SKU2");
            line(f, "B2", "L3", "SKU3");
            line(f, "B2", "L4", "SKU4");
            var sql = context.getBean(SqlSessionTemplate.class);
            for (var type : List.of(OrderBatchMapper.class, CoreOrderBindingMapper.class, OrderLineMapper.class,
                    CheckMapper.class, SettlementMapper.class, SettlementItemMapper.class, TableMapper.class,
                    TableOccupancyMapper.class))
                if (!sql.getConfiguration().hasMapper(type)) sql.getConfiguration().addMapper(type);

            var roots = mock(IndustryOrderPort.class);
            when(roots.getForStore(any(), anyString(), anyString())).thenAnswer(invocation -> {
                String order = invocation.getArgument(2);
                return switch (order) {
                    case "O1" -> result("O1", "S1", "WAIT_PAY", 3000L, null,
                            List.of(allocation("L1", 2, 2000), allocation("L2", 1, 1000)), null);
                    case "O2" -> result("O2", "S2", "WAIT_PAY", 2600L, 1500L,
                            List.of(allocation("L3", 1, 1800), allocation("L4", 1, 800)),
                            List.of(allocation("L3", 1, 1800), allocation("L4", 0, 0)));
                    default -> result(order, "S" + order.substring(1), "PAID", 900L, null, List.of(), null);
                };
            });
            var orderStatus = new ConcurrentHashMap<String, String>();
            var failCreate = new AtomicBoolean();
            var storeOrders = mock(IndustryStoreOrderPort.class);
            var created = new AtomicReference<IndustryStoreOrderPort.CreateCommand>();
            when(storeOrders.create(any())).thenAnswer(invocation -> {
                if (failCreate.get()) throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
                IndustryStoreOrderPort.CreateCommand c = invocation.getArgument(0);
                created.set(c);
                long total = c.lines().stream().mapToLong(IndustryStoreOrderPort.Line::amountMinor).sum() - c.discountMinor();
                // 带优惠的单，零售按试算时说好的应收建
                if (c.benefit() != null && c.benefit().expectedTotalMinor() != null)
                    total = c.benefit().expectedTotalMinor();
                String no = "SO-" + c.clientOrderNo();
                orderStatus.putIfAbsent(no, "AWAITING_PAYMENT");
                return new IndustryStoreOrderPort.View(no, c.clientOrderNo(), orderStatus.get(no), c.currency(), total, 0);
            });
            when(storeOrders.get(eq("E"), eq("A"), anyString())).thenAnswer(invocation -> {
                String no = invocation.getArgument(2);
                String status = orderStatus.get(no);
                return new IndustryStoreOrderPort.View(no, no.substring(3), status, "CNY", 4500,
                        "PAID".equals(status) ? 4500 : 0);
            });
            var service = new DiningPostpayCheckout(sql.getMapper(OrderBatchMapper.class), sql.getMapper(OrderLineMapper.class),
                    sql.getMapper(CoreOrderBindingMapper.class), sql.getMapper(CheckMapper.class),
                    sql.getMapper(SettlementMapper.class), sql.getMapper(SettlementItemMapper.class), () -> roots,
                    () -> storeOrders, new ObjectMapper(), Clock.systemUTC(), context.getBean(PlatformTransactionManager.class));
            test.accept(new Context(service, storeOrders, f, sql.getMapper(SettlementMapper.class), orderStatus, failCreate,
                    new OfflineTableBillPortImpl(sql.getMapper(TableMapper.class), sql.getMapper(TableOccupancyMapper.class), sql.getMapper(CheckMapper.class), service),
                    sql.getMapper(CheckMapper.class), sql, roots));
        });
    }

    private static void batch(Fixture f, String batch, String check, String status, String root, String sub) {
        f.sql().update("INSERT INTO fnb_order_batch(entity_no,batch_no,store_no,check_no,status,source,fulfillment,pay_mode) "
                + "VALUES('E',?,'A',?,?,'WAITER','DINE_IN','POSTPAY')", batch, check, status);
        f.sql().update("INSERT INTO fnb_core_order_binding(entity_no,binding_no,batch_no,payment_root_no,store_order_no,status) "
                + "VALUES('E',?,?,?,?,'BOUND')", "BIND" + batch, batch, root, sub);
    }

    /** 5 号桌（桌台号 T1）C1 的入座时间 */
    private static final Instant SEATED = Instant.parse("2026-12-17T04:00:00Z");

    private static void occupy(Fixture f, String table, String check, Instant started) {
        f.sql().update("INSERT INTO fnb_table_occupancy(entity_no,occupancy_no,table_no,check_no,started_at) VALUES('E',?,?,?,?)",
                "OCC-" + check, table, check, LocalDateTime.ofInstant(started, ZoneOffset.UTC));
    }

    private static PaidTable paidTable(String code, Instant at, long total) {
        return new PaidTable("E", "A", "STAFF", code, "OFF-1", at, "CNY", total);
    }

    private static void line(Fixture f, String batch, String ref, String sku) {
        f.sql().update("INSERT INTO fnb_order_line(entity_no,food_line_no,batch_no,sku_no,qty,source_line_ref) "
                + "VALUES('E',?,?,?,1,?)", "F" + ref, batch, sku, ref);
    }

    private static IndustryOrderPort.Allocation allocation(String line, int qty, long amount) {
        return new IndustryOrderPort.Allocation(line, "c", 1L, qty, amount, "CNY", "h", null, null);
    }

    private static IndustryOrderPort.Result result(String order, String sub, String status, long amount, Long effective,
            List<IndustryOrderPort.Allocation> allocations, List<IndustryOrderPort.Allocation> effectiveAllocations) {
        return new IndustryOrderPort.Result(order, sub, "Q", status, "CNY", amount, 1, 3, allocations, "POSTPAY",
                "FULFILLING", true, null, effective, null, effectiveAllocations, null);
    }

    private static ErrorCode code(Runnable action) {
        try { action.run(); } catch (BizException e) { return e.errorCode(); }
        throw new AssertionError("expected BizException");
    }

    private static FnbSettlement row(Context c, String number) {
        return c.settlements().selectOne(Wrappers.<FnbSettlement>lambdaQuery().eq(FnbSettlement::getSettlementNo, number));
    }

    private static String checkStatus(Context c) {
        return c.f().sql().queryForObject("SELECT status FROM fnb_check WHERE check_no='C1'", String.class);
    }

    @Test void checkoutBuildsOneStoreOrderFromEveryUnpaidBatch() {
        run(c -> {
            var view = c.service().checkout("E", "A", "STAFF", "C1", "k1");
            assertThat(view.status()).isEqualTo("COLLECTING");
            assertThat(view.batchNo()).isNull();
            assertThat(view.checkNo()).isEqualTo("C1");
            assertThat(view.dueMinor()).isEqualTo(4500);
            assertThat(view.storeOrderNo()).isEqualTo("SO-" + view.settlementNo());
            assertThat(view.orderNo()).isEqualTo(view.storeOrderNo());

            var command = ArgumentCaptor.forClass(IndustryStoreOrderPort.CreateCommand.class);
            verify(c.storeOrders()).create(command.capture());
            var sent = command.getValue();
            assertThat(sent.caller()).isEqualTo("FOOD");
            assertThat(sent.fulfillment()).isEqualTo("DINE_IN");
            assertThat(sent.clientOrderNo()).isEqualTo(view.settlementNo());
            // 全退的 L4 不列；B2 退后差额 300 记整单优惠；已单独付清的 B3 不进单
            assertThat(sent.lines()).extracting(l -> l.sourceBatchNo() + ":" + l.skuNo() + ":" + l.quantity() + ":" + l.amountMinor())
                    .containsExactly("B1:SKU1:2:2000", "B1:SKU2:1:1000", "B2:SKU3:1:1800");
            assertThat(sent.discountMinor()).isEqualTo(300);

            var items = c.f().sql().queryForList("SELECT payment_root_no,store_order_no,due_amount,scope_key FROM fnb_settlement_item "
                    + "WHERE settlement_no=? ORDER BY id", view.settlementNo());
            assertThat(items).extracting(r -> r.get("PAYMENT_ROOT_NO") + ":" + r.get("STORE_ORDER_NO") + ":" + r.get("DUE_AMOUNT") + ":" + r.get("SCOPE_KEY"))
                    .containsExactly("O1:" + view.storeOrderNo() + ":3000:CHECK:C1:B1", "O2:" + view.storeOrderNo() + ":1500:CHECK:C1:B2");
            assertThat(row(c, view.settlementNo()).getCoreCashierRef()).isEqualTo(view.storeOrderNo());

            // 同键重放、换键再结（换机器、App 重开）都回原单、不再建单；这时加菜被挡住
            assertThat(c.service().checkout("E", "A", "STAFF", "C1", "k1").settlementNo()).isEqualTo(view.settlementNo());
            assertThat(c.service().checkout("E", "A", "STAFF", "C1", "k2").storeOrderNo()).isEqualTo(view.storeOrderNo());
            verify(c.storeOrders(), times(1)).create(any());
            assertThat(c.settlements().activeCheckoutCount("E", "C1")).isEqualTo(1);
            assertThat(c.settlements().activeCheckoutCount("E", "C2")).isZero();
        });
    }

    @Test void batchWithoutARetailOrderIsBilledFromItsLinesLessApprovedReturns() {
        run(c -> {
            var db = c.f().sql();
            var sql = c.sql();
            for (var type : List.of(ReturnMapper.class, ReturnItemMapper.class, OrderComponentMapper.class))
                if (!sql.getConfiguration().hasMapper(type)) sql.getConfiguration().addMapper(type);
            create(c.f(), FnbReturn.class);
            create(c.f(), FnbReturnItem.class);
            create(c.f(), FnbOrderComponent.class);
            c.service().withReturns(sql.getMapper(OrderComponentMapper.class), sql.getMapper(ReturnMapper.class),
                    sql.getMapper(ReturnItemMapper.class));
            db.update("INSERT INTO fnb_check(entity_no,check_no,store_no,status,pay_mode) VALUES('E','C3','A','OPEN','POSTPAY')");
            // 开关打开时送厨的批次：没有零售订单的对应关系；两道菜 L5×2=2000、L6×1=500，冻结的试算合计 2500
            var quote = new PricingCheckoutPort.QuoteVO("Q", "ISSUED", null, 1, "h", "CNY", List.of(
                    new PricingCheckoutPort.LineVO("L5", "c5", null, "MAIN", "G5", "SKU5", null, null, 2000, 2000, 0, 2000, null),
                    new PricingCheckoutPort.LineVO("L6", "c6", null, "MAIN", "G6", "SKU6", null, null, 500, 500, 0, 500, null)),
                    new PricingCheckoutPort.TotalsVO(2500, 0, 2500, 0, 2500, 2500), "d".repeat(64));
            db.update("INSERT INTO fnb_order_batch(entity_no,batch_no,store_no,check_no,status,source,fulfillment,pay_mode,"
                    + "cart_version,frozen_request) VALUES('E','U1','A','C3','ACCEPTED','WAITER','DINE_IN','POSTPAY',1,?)",
                    new ObjectMapper().writeValueAsString(Map.of("quote", quote)));
            db.update("INSERT INTO fnb_order_line(entity_no,food_line_no,batch_no,sku_no,qty,source_line_ref) "
                    + "VALUES('E','FL5','U1','SKU5',2,'L5'),('E','FL6','U1','SKU6',1,'L6')");
            // 退了一份 L5 并已核准；另有一张撤回的不算
            db.update("INSERT INTO fnb_return(entity_no,return_no,store_no,batch_no,status) "
                    + "VALUES('E','R1','A','U1','APPROVED'),('E','R2','A','U1','CANCELLED')");
            db.update("INSERT INTO fnb_return_item(entity_no,return_item_no,return_no,food_line_no,qty) "
                    + "VALUES('E','RI1','R1','FL5',1),('E','RI2','R2','FL6',1)");

            var view = c.service().checkout("E", "A", "STAFF", "C3", "k-u1");
            assertThat(view.dueMinor()).isEqualTo(1500);
            var command = ArgumentCaptor.forClass(IndustryStoreOrderPort.CreateCommand.class);
            verify(c.storeOrders()).create(command.capture());
            assertThat(command.getValue().lines())
                    .extracting(l -> l.sourceBatchNo() + ":" + l.skuNo() + ":" + l.quantity() + ":" + l.amountMinor())
                    .containsExactly("U1:SKU5:1:1000", "U1:SKU6:1:500");
            // 没有零售根单，明细记成这次结帐建的门店订单
            assertThat(db.queryForObject("SELECT payment_root_no FROM fnb_settlement_item WHERE settlement_no=?",
                    String.class, view.settlementNo())).isEqualTo(view.storeOrderNo());

            // 退菜还没定案时不能结帐
            db.update("INSERT INTO fnb_check(entity_no,check_no,store_no,status,pay_mode) VALUES('E','C4','A','OPEN','POSTPAY')");
            db.update("INSERT INTO fnb_order_batch(entity_no,batch_no,store_no,check_no,status,source,fulfillment,pay_mode,"
                    + "cart_version,frozen_request) SELECT entity_no,'U2',store_no,'C4',status,source,fulfillment,pay_mode,"
                    + "cart_version,frozen_request FROM fnb_order_batch WHERE batch_no='U1'");
            db.update("INSERT INTO fnb_order_line(entity_no,food_line_no,batch_no,sku_no,qty,source_line_ref) "
                    + "VALUES('E','FL7','U2','SKU5',2,'L5'),('E','FL8','U2','SKU6',1,'L6')");
            db.update("INSERT INTO fnb_return(entity_no,return_no,store_no,batch_no,status) "
                    + "VALUES('E','R3','A','U2','BUSINESS_REQUESTED')");
            assertThatThrownBy(() -> c.service().checkout("E", "A", "STAFF", "C4", "k-u2"))
                    .isInstanceOf(BizException.class);

            // 退加料：L7 两份主菜 1000 加两份加料 200；核准退掉一份加料，只扣 200 × 1/2 = 100
            var withAddon = new PricingCheckoutPort.QuoteVO("Q7", "ISSUED", null, 1, "h", "CNY", List.of(
                    new PricingCheckoutPort.LineVO("L7", "m7", null, "MAIN", "G7", "SKU7", null, null, 1000, 1000, 0, 1000, null),
                    new PricingCheckoutPort.LineVO("L7", "a7", null, "ADDON", "G8", "SKU8", null, null, 200, 200, 0, 200, null)),
                    new PricingCheckoutPort.TotalsVO(1200, 0, 1200, 0, 1200, 1200), "d".repeat(64));
            db.update("INSERT INTO fnb_check(entity_no,check_no,store_no,status,pay_mode) VALUES('E','C5','A','OPEN','POSTPAY')");
            db.update("INSERT INTO fnb_order_batch(entity_no,batch_no,store_no,check_no,status,source,fulfillment,pay_mode,"
                    + "cart_version,frozen_request) VALUES('E','U3','A','C5','ACCEPTED','WAITER','DINE_IN','POSTPAY',1,?)",
                    new ObjectMapper().writeValueAsString(Map.of("quote", withAddon)));
            db.update("INSERT INTO fnb_order_line(entity_no,food_line_no,batch_no,sku_no,qty,source_line_ref) "
                    + "VALUES('E','FL9','U3','SKU7',2,'L7')");
            db.update("INSERT INTO fnb_order_component(entity_no,component_no,food_line_no,source_component_ref,qty) "
                    + "VALUES('E','FC1','FL9','a7',2)");
            db.update("INSERT INTO fnb_return(entity_no,return_no,store_no,batch_no,status) VALUES('E','R4','A','U3','APPROVED')");
            db.update("INSERT INTO fnb_return_item(entity_no,return_item_no,return_no,food_line_no,component_no,qty) "
                    + "VALUES('E','RI4','R4','FL9','FC1',1)");
            assertThat(c.service().checkout("E", "A", "STAFF", "C5", "k-u3").dueMinor()).isEqualTo(1100);
        });
    }

    /** 结帐后退菜靠快照找到订单上的行；退过一份的菜，订单上的件数也要是退后的。 */
    @Test void checkoutRemembersWhichDishEachOrderLineIsAndCountsOnlyWhatWasKept() {
        run(c -> {
            var sql = c.sql();
            for (var type : List.of(ReturnMapper.class, ReturnItemMapper.class, OrderComponentMapper.class))
                if (!sql.getConfiguration().hasMapper(type)) sql.getConfiguration().addMapper(type);
            create(c.f(), FnbReturn.class);
            create(c.f(), FnbReturnItem.class);
            create(c.f(), FnbOrderComponent.class);
            c.service().withReturns(sql.getMapper(OrderComponentMapper.class), sql.getMapper(ReturnMapper.class),
                    sql.getMapper(ReturnItemMapper.class));
            c.f().sql().update("UPDATE fnb_order_line SET qty=2 WHERE food_line_no='FL1'");
            c.f().sql().update("INSERT INTO fnb_return(entity_no,return_no,store_no,batch_no,status) "
                    + "VALUES('E','R1','A','B1','APPROVED')");
            c.f().sql().update("INSERT INTO fnb_return_item(entity_no,return_item_no,return_no,food_line_no,qty) "
                    + "VALUES('E','RI1','R1','FL1',1)");
            var view = c.service().checkout("E", "A", "STAFF", "C1", "k1");
            var command = ArgumentCaptor.forClass(IndustryStoreOrderPort.CreateCommand.class);
            verify(c.storeOrders()).create(command.capture());
            assertThat(command.getValue().lines()).extracting(l -> l.skuNo() + ":" + l.quantity())
                    .containsExactly("SKU1:1", "SKU2:1", "SKU3:1");
            assertThat(new ObjectMapper().readTree(row(c, view.settlementNo()).getRequestSnapshot())
                    .path("foodLineNos").toString()).isEqualTo("[\"FL1\",\"FL2\",\"FL3\"]");
        });
    }

    @Test void undecidedReturnBlocksCheckoutAndGivesTheTableBack() {
        run(c -> {
            var sql = c.sql();
            for (var type : List.of(ReturnMapper.class, ReturnItemMapper.class, OrderComponentMapper.class))
                if (!sql.getConfiguration().hasMapper(type)) sql.getConfiguration().addMapper(type);
            create(c.f(), FnbReturn.class);
            create(c.f(), FnbReturnItem.class);
            create(c.f(), FnbOrderComponent.class);
            c.service().withReturns(sql.getMapper(OrderComponentMapper.class), sql.getMapper(ReturnMapper.class),
                    sql.getMapper(ReturnItemMapper.class));
            // 有零售订单的批次（默认模式）
            c.f().sql().update("INSERT INTO fnb_return(entity_no,return_no,store_no,batch_no,status) "
                    + "VALUES('E','R1','A','B1','BUSINESS_REQUESTED')");
            assertThat(code(() -> c.service().checkout("E", "A", "STAFF", "C1", "k1")))
                    .isEqualTo(ErrorCode.FOOD_RETURN_PENDING);
            assertThat(checkStatus(c)).isEqualTo("OPEN");
            c.f().sql().update("UPDATE fnb_return SET status='REJECTED'");
            assertThat(c.service().checkout("E", "A", "STAFF", "C1", "k2").dueMinor()).isEqualTo(4500);
        });
    }

    private static void create(Fixture f, Class<?> entity) {
        var table = TableInfoHelper.getTableInfo(entity);
        var columns = new StringBuilder("id BIGINT AUTO_INCREMENT PRIMARY KEY");
        for (var field : table.getFieldList()) {
            Class<?> type = field.getPropertyType();
            String sqlType = type == Long.class || type == Integer.class ? "BIGINT"
                    : type == BigDecimal.class ? "DECIMAL(18,6)"
                    : type == LocalDateTime.class ? "DATETIME(3)" : "VARCHAR(255)";
            String column = field.getColumn();
            String fallback = "tenant_no".equals(column) ? " DEFAULT 'MAIN'"
                    : "deleted".equals(column) || "version".equals(column) ? " DEFAULT 0" : "";
            columns.append(',').append(column).append(' ').append(sqlType).append(fallback);
        }
        f.sql().execute("CREATE TABLE " + table.getTableName() + " (" + columns + ")");
    }

    @Test void paidStoreOrderSettlesAndClosesCheck() {
        run(c -> {
            var published = new ArrayList<CheckChanged>();
            var trail = new ArrayList<String>();
            c.service().withEvents((event, options) -> {
                trail.add(event.eventType() + ":" + switch (event) {
                    case CheckChanged changed -> changed.action();
                    case DiningSettlementChanged changed -> changed.action();
                    default -> "?";
                });
                if (event instanceof CheckChanged changed && "CLOSE".equals(changed.action())) published.add(changed);
                return null;
            });
            var view = c.service().checkout("E", "A", "STAFF", "C1", "k1");
            // 还没付：结帐单不动，预点单停在结帐中
            assertThat(c.service().recover(row(c, view.settlementNo())).status()).isEqualTo("COLLECTING");
            assertThat(checkStatus(c)).isEqualTo("SETTLING");
            c.orderStatus().put(view.storeOrderNo(), "PAID");
            var settled = c.service().recover(row(c, view.settlementNo()));
            assertThat(settled.status()).isEqualTo("SETTLED");
            assertThat(checkStatus(c)).isEqualTo("CLOSED");
            assertThat(c.f().sql().queryForObject("SELECT closed_at FROM fnb_check WHERE check_no='C1'", Object.class)).isNotNull();
            // 再收到一次事件：幂等
            assertThat(c.service().recover(row(c, view.settlementNo())).status()).isEqualTo("SETTLED");
            assertThat(c.settlements().activeCheckoutCount("E", "C1")).isZero();
            // M10 P1：预点单转结帐中、开始收款、付清、关单各发一次，同一桌按这个顺序
            assertThat(trail).containsExactly("FOOD_CHECK_CHANGED:SETTLING", "DINING_SETTLEMENT_CHANGED:STARTED",
                    "DINING_SETTLEMENT_CHANGED:SETTLED", "FOOD_CHECK_CHANGED:CLOSE");
            // 关单只发一次「预点单变更」，入桌一侧据此撤这张预点单的顾客会话
            assertThat(published).singleElement().satisfies(event -> {
                assertThat(event.checkNo()).isEqualTo("C1");
                assertThat(event.action()).isEqualTo("CLOSE");
                assertThat(event.after().status()).isEqualTo("CLOSED");
            });
        });
    }

    @Test void batchAcceptedAfterCheckoutKeepsCheckOpenWhenPaid() {
        run(c -> {
            var view = c.service().checkout("E", "A", "STAFF", "C1", "k1");
            batch(c.f(), "B4", "C1", "ACCEPTED", "O4", "S4");
            c.orderStatus().put(view.storeOrderNo(), "PAID");
            assertThat(c.service().recover(row(c, view.settlementNo())).status()).isEqualTo("SETTLED");
            assertThat(checkStatus(c)).isEqualTo("OPEN");
        });
    }

    @Test void cancelledStoreOrderReleasesCheckForAnotherCheckout() {
        run(c -> {
            var view = c.service().checkout("E", "A", "STAFF", "C1", "k1");
            c.orderStatus().put(view.storeOrderNo(), "CANCELLED");
            assertThat(c.service().recover(row(c, view.settlementNo())).status()).isEqualTo("CANCELLED");
            assertThat(checkStatus(c)).isEqualTo("OPEN");
            assertThat(c.settlements().activeCheckoutCount("E", "C1")).isZero();
            var again = c.service().checkout("E", "A", "STAFF", "C1", "k2");
            assertThat(again.settlementNo()).isNotEqualTo(view.settlementNo());
            assertThat(again.status()).isEqualTo("COLLECTING");
        });
    }

    private static void cancelsOnAsk(Context c) {
        when(c.storeOrders().cancel(eq("E"), eq("A"), anyString(), anyString(), anyString())).thenAnswer(call -> {
            c.orderStatus().put(call.getArgument(3), "CANCELLED");
            return new IndustryStoreOrderPort.View(call.getArgument(3), null, "CANCELLED", "CNY", 4500, 0);
        });
    }

    /** 店员取消没收过钱的结帐：零售记的是这位店员，桌台回到用餐中；重送、版本旧了都不会取消第二张 */
    @Test void staffCancelsAnUncollectedCheckoutOnce() {
        run(c -> {
            cancelsOnAsk(c);
            var view = c.service().checkout("E", "A", "STAFF", "C1", "k1");
            assertThat(code(() -> c.service().cancel(row(c, view.settlementNo()), "WAITER", view.version() + 1, "加菜")))
                    .isEqualTo(ErrorCode.CONFLICT);
            verify(c.storeOrders(), never()).cancel(any(), any(), any(), any(), any());

            assertThat(c.service().cancel(row(c, view.settlementNo()), "WAITER", view.version(), "加菜").status())
                    .isEqualTo("CANCELLED");
            assertThat(checkStatus(c)).isEqualTo("OPEN");
            var again = c.service().checkout("E", "A", "STAFF", "C1", "k2");
            assertThat(c.service().cancel(row(c, view.settlementNo()), "WAITER", view.version(), "加菜").status())
                    .isEqualTo("CANCELLED");
            verify(c.storeOrders(), times(1)).cancel("E", "A", "WAITER", view.storeOrderNo(), "加菜");
            assertThat(row(c, again.settlementNo()).getStatus()).isEqualTo("COLLECTING");
        });
    }

    /** 收过钱的（退光了也算）不去取消；零售拦下的原样回，结帐单和桌台都不动 */
    @Test void staffCannotCancelOnceMoneyWasTaken() {
        run(c -> {
            var view = c.service().checkout("E", "A", "STAFF", "C1", "k1");
            for (long[] money : new long[][] {{100, 0}, {100, 100}, {0, 100}}) {
                doReturn(new IndustryStoreOrderPort.View(view.storeOrderNo(), view.settlementNo(), "AWAITING_PAYMENT",
                        "CNY", 4500, money[0], money[1])).when(c.storeOrders()).get("E", "A", view.storeOrderNo());
                assertThat(code(() -> c.service().cancel(row(c, view.settlementNo()), "WAITER", view.version(), "加菜")))
                        .isEqualTo(ErrorCode.STORE_ORDER_STATE_INVALID);
            }
            verify(c.storeOrders(), never()).cancel(any(), any(), any(), any(), any());

            doReturn(new IndustryStoreOrderPort.View(view.storeOrderNo(), view.settlementNo(), "AWAITING_PAYMENT",
                    "CNY", 4500, 0)).when(c.storeOrders()).get("E", "A", view.storeOrderNo());
            doThrow(BizException.of(ErrorCode.STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS)).when(c.storeOrders())
                    .cancel(any(), any(), any(), any(), any());
            assertThat(code(() -> c.service().cancel(row(c, view.settlementNo()), "WAITER", view.version(), "加菜")))
                    .isEqualTo(ErrorCode.STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS);
            assertThat(row(c, view.settlementNo()).getStatus()).isEqualTo("COLLECTING");
            assertThat(checkStatus(c)).isEqualTo("SETTLING");
        });
    }

    /** 零售已经取消、餐饮还没收尾就断了：店员再点一次补完，恢复任务也走同一段 */
    @Test void staffCancelFinishesWhatWasInterrupted() {
        run(c -> {
            var view = c.service().checkout("E", "A", "STAFF", "C1", "k1");
            c.orderStatus().put(view.storeOrderNo(), "CANCELLED");
            assertThat(c.service().cancel(row(c, view.settlementNo()), "WAITER", view.version(), "加菜").status())
                    .isEqualTo("CANCELLED");
            assertThat(checkStatus(c)).isEqualTo("OPEN");
            verify(c.storeOrders(), never()).cancel(any(), any(), any(), any(), any());
        });
    }

    /** 门店订单刚取消、取消事件还没处理到：直接再结帐，不会回那张已取消的单 */
    @Test void checkoutRightAfterCancelOpensANewOne() {
        run(c -> {
            var trail = new ArrayList<String>();
            c.service().withEvents((event, options) -> {
                if (event instanceof CheckChanged changed) trail.add("CHECK:" + changed.action());
                if (event instanceof DiningSettlementChanged changed) trail.add("SETTLEMENT:" + changed.action());
                return null;
            });
            var view = c.service().checkout("E", "A", "STAFF", "C1", "k1");
            c.orderStatus().put(view.storeOrderNo(), "CANCELLED");
            var again = c.service().checkout("E", "A", "STAFF", "C1", "k2");
            // 取消：结帐单取消、预点单退回开着，再结一次重新转结帐中
            assertThat(trail).containsExactly("CHECK:SETTLING", "SETTLEMENT:STARTED", "SETTLEMENT:CANCELLED",
                    "CHECK:REOPEN", "CHECK:SETTLING", "SETTLEMENT:STARTED");
            assertThat(again.storeOrderNo()).isNotEqualTo(view.storeOrderNo());
            assertThat(again.status()).isEqualTo("COLLECTING");
            assertThat(row(c, view.settlementNo()).getStatus()).isEqualTo("CANCELLED");
        });
    }

    @Test void interruptedCreateIsCompletedByRecovery() {
        run(c -> {
            c.failCreate().set(true);
            assertThat(code(() -> c.service().checkout("E", "A", "STAFF", "C1", "k1")))
                    .isEqualTo(ErrorCode.PRICING_OWNER_UNSUPPORTED);
            var frozen = c.settlements().selectOne(Wrappers.<FnbSettlement>lambdaQuery().eq(FnbSettlement::getQuoteRef, "CHECK:C1"));
            assertThat(frozen.getStatus()).isEqualTo("FROZEN");
            // 冻结中同样挡加菜；结帐单已经落下，预点单留在结帐中等轮询接着做
            assertThat(c.settlements().activeCheckoutCount("E", "C1")).isEqualTo(1);
            assertThat(checkStatus(c)).isEqualTo("SETTLING");
            c.failCreate().set(false);
            var recovered = c.service().recover(frozen);
            assertThat(recovered.status()).isEqualTo("COLLECTING");
            assertThat(recovered.storeOrderNo()).isEqualTo("SO-" + frozen.getSettlementNo());
        });
    }

    /** 不锁预点单：同一张预点单同时只有一个请求能把它从开着改成结帐中（开发方案 §3.3）。 */
    @Test void onlyOneCheckoutCanMoveTheCheckToSettling() {
        run(c -> {
            // 另一个结帐请求刚把预点单置为结帐中、结帐单还没落下
            c.f().sql().update("UPDATE fnb_check SET status='SETTLING',updated_at=? WHERE check_no='C1'",
                    java.sql.Timestamp.valueOf(java.time.LocalDateTime.now()));
            assertThat(code(() -> c.service().checkout("E", "A", "STAFF", "C1", "k1"))).isEqualTo(ErrorCode.CONFLICT);
            assertThat(checkStatus(c)).isEqualTo("SETTLING");
            assertThat(c.settlements().activeCheckoutCount("E", "C1")).isZero();
            var state = new CheckSettlementState(c.checks());
            // 还没超时：不动
            assertThat(state.reopenStale(Duration.ofMinutes(10), 10, (e, n) -> false)).isZero();
            // 有进行中的结帐单：不动
            assertThat(state.reopenStale(Duration.ofSeconds(-5), 10, (e, n) -> true)).isZero();
            assertThat(checkStatus(c)).isEqualTo("SETTLING");
            // 超时又没有结帐单（发起后进程中断）：退回开着，可以再结
            assertThat(state.reopenStale(Duration.ofSeconds(-5), 10, (e, n) -> false)).isOne();
            assertThat(checkStatus(c)).isEqualTo("OPEN");
            assertThat(c.service().checkout("E", "A", "STAFF", "C1", "k1").status()).isEqualTo("COLLECTING");
            assertThat(checkStatus(c)).isEqualTo("SETTLING");
        });
    }

    @Test void pendingBatchOrClosedCheckRefusesCheckout() {
        run(c -> {
            batch(c.f(), "B5", "C1", "PLACING", "O5", "S5");
            assertThat(code(() -> c.service().checkout("E", "A", "STAFF", "C1", "k1"))).isEqualTo(ErrorCode.CONFLICT);
            // 没结成：预点单退回开着，这桌照常营业
            assertThat(checkStatus(c)).isEqualTo("OPEN");
            c.f().sql().update("UPDATE fnb_order_batch SET status='CANCELLED' WHERE batch_no='B5'");
            c.f().sql().update("UPDATE fnb_check SET status='CLOSED' WHERE check_no='C1'");
            assertThat(code(() -> c.service().checkout("E", "A", "STAFF", "C1", "k1"))).isEqualTo(ErrorCode.CONFLICT);
            assertThat(code(() -> c.service().checkout("E", "Z", "STAFF", "C1", "k1"))).isEqualTo(ErrorCode.NOT_FOUND);
        });
    }

    /** 断网收了 5 号桌的现金：补传时结这桌的帐，付清后关桌；付款前重送回同一张单 */
    @Test void cashTakenOfflineSettlesTheTableItWasPaidAt() {
        run(c -> {
            var at = SEATED.plusSeconds(3600);
            var order = c.offline().storeOrderOf(paidTable("5", at, 4500)).orElseThrow();
            assertThat(c.offline().storeOrderOf(paidTable("5", at, 4500))).contains(order);
            c.orderStatus().put(order, "PAID");
            assertThat(c.service().recover(row(c, order.substring(3))).status()).isEqualTo("SETTLED");
            assertThat(checkStatus(c)).isEqualTo("CLOSED");

            // 桌清了又坐下一桌客人：不会结到他们头上（关桌后的重送由核心按幂等键回原单）
            c.f().sql().update("UPDATE fnb_table_occupancy SET ended_at=? WHERE check_no='C1'",
                    LocalDateTime.ofInstant(at.plusSeconds(60), ZoneOffset.UTC));
            occupy(c.f(), "T1", "C2", at.plusSeconds(120));
            assertThat(c.offline().storeOrderOf(paidTable("5", at, 4500))).isEmpty();
            verify(c.storeOrders(), times(1)).create(any());
        });
    }

    /** 别的机器已经按过结帐、还没收钱：用那一张；收过一部分的不用，免得多收 */
    @Test void cashTakenOfflineUsesTheBillAlreadyOpenUnlessItHasMoney() {
        run(c -> {
            var view = c.service().checkout("E", "A", "STAFF", "C1", "k1");
            var paid = paidTable("5", SEATED.plusSeconds(3600), 4500);
            assertThat(c.offline().storeOrderOf(paid)).contains(view.storeOrderNo());
            when(c.storeOrders().get("E", "A", view.storeOrderNo())).thenReturn(new IndustryStoreOrderPort.View(
                    view.storeOrderNo(), view.settlementNo(), "AWAITING_PAYMENT", "CNY", 4500, 1000));
            assertThat(c.offline().storeOrderOf(paid)).isEmpty();
        });
    }

    /** 对不上的都不碰这桌：金额、币别不同，收款之后才入座，拼桌分不清是谁，没这张桌，还有没落定的批次 */
    @Test void cashTakenOfflineLeavesATableItCannotMatchAlone() {
        run(c -> {
            var at = SEATED.plusSeconds(3600);
            assertThat(c.offline().storeOrderOf(paidTable("5", at, 4400))).isEmpty();
            assertThat(c.offline().storeOrderOf(new PaidTable("E", "A", "STAFF", "5", "OFF-1", at, "TWD", 4500))).isEmpty();
            assertThat(c.offline().storeOrderOf(paidTable("5", SEATED.minusSeconds(1), 4500))).isEmpty();
            assertThat(c.offline().storeOrderOf(paidTable("6", at, 4500))).isEmpty();
            batch(c.f(), "B5", "C1", "PLACING", "O5", "S5");
            assertThat(c.offline().storeOrderOf(paidTable("5", at, 4500))).isEmpty();
            c.f().sql().update("UPDATE fnb_order_batch SET status='CANCELLED' WHERE batch_no='B5'");
            occupy(c.f(), "T1", "C2", SEATED);
            assertThat(c.offline().storeOrderOf(paidTable("5", at, 4500))).isEmpty();
            assertThat(c.settlements().selectCount(null)).isZero();
            // 拼桌的另一桌付清了、还在等菜：不会再付一次，收的就是没付的那桌
            c.f().sql().update("INSERT INTO fnb_check(entity_no,check_no,store_no,status,pay_mode) VALUES('E','C2','A','CLOSED','POSTPAY')");
            assertThat(c.offline().storeOrderOf(paidTable("5", at, 4500))).isPresent();
        });
    }

    // ------------------------------------------------------------------ 会员、活动、券（TDD-行业结账用活动和券 §2.3）

    private static final DiningCheckoutBenefit AUTO = new DiningCheckoutBenefit("M1", "AUTO", null, "CP-1");

    private static void quoted(Context c, long total, Discount... discounts) {
        when(c.storeOrders().quote(any())).thenReturn(
                new IndustryStoreOrderPort.Quote(total + 1000, total, List.of(discounts)));
    }

    private static final Discount ACTIVITY = new Discount(Discount.ACTIVITY, "A1", "满减", 400);
    private static final Discount COUPON = new Discount(Discount.COUPON, "CP-1", "一百券", 100);

    /** 没选优惠：不试算，建单命令与从前一样 */
    @Test void checkoutWithoutAChoiceNeverAsksForAQuote() {
        run(c -> {
            var view = c.service().checkout("E", "A", "STAFF", "C1", "k1");
            var command = ArgumentCaptor.forClass(IndustryStoreOrderPort.CreateCommand.class);
            verify(c.storeOrders()).create(command.capture());
            verify(c.storeOrders(), never()).quote(any());
            assertThat(command.getValue().benefit()).isNull();
            assertThat(view.discounts()).isNull();
            assertThat(row(c, view.settlementNo()).getRequestSnapshot()).doesNotContain("promotion");
        });
    }

    /** 自动带出的活动在冻结时定成点名的，建单带着优惠后的应收去核对 */
    @Test void chosenBenefitsAreFrozenAndSentWithTheExpectedTotal() {
        run(c -> {
            quoted(c, 4000, ACTIVITY, COUPON);
            var view = c.service().checkout("E", "A", "STAFF", "C1", "k1", AUTO, null);
            assertThat(view.dueMinor()).isEqualTo(4000);
            assertThat(view.discounts()).containsExactly(ACTIVITY, COUPON);
            var command = ArgumentCaptor.forClass(IndustryStoreOrderPort.CreateCommand.class);
            verify(c.storeOrders()).create(command.capture());
            assertThat(command.getValue().memberNo()).isEqualTo("M1");
            assertThat(command.getValue().benefit()).isEqualTo(new IndustryStoreOrderPort.Benefit(
                    IndustryStoreOrderPort.Benefit.EXPLICIT, List.of("A1"), "CP-1", 4000L));
            // 正在收：同样的选择回原单，换了选择要先取消
            assertThat(c.service().checkout("E", "A", "STAFF", "C1", "k2", AUTO, null).settlementNo())
                    .isEqualTo(view.settlementNo());
            assertThat(code(() -> c.service().checkout("E", "A", "STAFF", "C1", "k3",
                    new DiningCheckoutBenefit("M1", null, null, null), null))).isEqualTo(ErrorCode.CONFLICT);
        });
    }

    /** 试算就用不上：不落结帐单，这桌退回用餐中 */
    @Test void aChoiceRefusedByTheQuoteLeavesNoSettlement() {
        run(c -> {
            when(c.storeOrders().quote(any())).thenThrow(BizException.of(ErrorCode.COUPON_NOT_APPLICABLE));
            assertThat(code(() -> c.service().checkout("E", "A", "STAFF", "C1", "k1", AUTO, null)))
                    .isEqualTo(ErrorCode.COUPON_NOT_APPLICABLE);
            assertThat(c.settlements().selectCount(null)).isZero();
            assertThat(checkStatus(c)).isEqualTo("OPEN");
        });
    }

    /** 试算之后名额被别人抢走：结帐单取消、这桌退回，换个选择能再结 */
    @Test void aChoiceRefusedWhileCreatingCancelsTheSettlementAndGivesTheTableBack() {
        run(c -> {
            quoted(c, 4000, ACTIVITY, COUPON);
            doThrow(BizException.of(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE)).when(c.storeOrders()).create(any());
            assertThat(code(() -> c.service().checkout("E", "A", "STAFF", "C1", "k1", AUTO, null)))
                    .isEqualTo(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE);
            assertThat(c.settlements().activeCheckoutCount("E", "C1")).isZero();
            assertThat(checkStatus(c)).isEqualTo("OPEN");
        });
    }

    /** 建单结果不明（核心不可用）：结帐单留着；轮询再送时被明确拒绝，才取消并退回桌台 */
    @Test void recoveryClosesASettlementWhoseBenefitsAreGone() {
        run(c -> {
            quoted(c, 4000, ACTIVITY, COUPON);
            c.failCreate().set(true);
            assertThat(code(() -> c.service().checkout("E", "A", "STAFF", "C1", "k1", AUTO, null)))
                    .isEqualTo(ErrorCode.PRICING_OWNER_UNSUPPORTED);
            var frozen = c.settlements().selectOne(
                    Wrappers.<FnbSettlement>lambdaQuery().eq(FnbSettlement::getQuoteRef, "CHECK:C1"));
            assertThat(frozen.getStatus()).isEqualTo("FROZEN");
            assertThat(checkStatus(c)).isEqualTo("SETTLING");
            doThrow(BizException.of(ErrorCode.PRICE_CHANGED)).when(c.storeOrders()).create(any());
            assertThat(c.service().recover(frozen).status()).isEqualTo("CANCELLED");
            assertThat(checkStatus(c)).isEqualTo("OPEN");
        });
    }

    /** 取消后加了菜再结：按新的一桌重新试算，不沿用上一次的价 */
    @Test void aNewCheckoutAfterCancelIsPricedAgain() {
        run(c -> {
            quoted(c, 4000, ACTIVITY, COUPON);
            var first = c.service().checkout("E", "A", "STAFF", "C1", "k1", AUTO, null);
            c.orderStatus().put(first.storeOrderNo(), "CANCELLED");
            c.service().recover(row(c, first.settlementNo()));
            line(c.f(), "B1", "L9", "SKU9");
            quoted(c, 3500, ACTIVITY);
            var second = c.service().checkout("E", "A", "STAFF", "C1", "k2", AUTO, null);
            assertThat(second.settlementNo()).isNotEqualTo(first.settlementNo());
            assertThat(second.dueMinor()).isEqualTo(3500);
            verify(c.storeOrders(), times(2)).quote(any());
        });
    }

    private static List<?> unavailable(Runnable action) {
        try { action.run(); } catch (BizDetailedException e) {
            assertThat(e.errorCode()).isEqualTo(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE);
            return (List<?>) e.details().get("unavailableActivityNos");
        }
        throw new AssertionError("expected BizDetailedException");
    }

    /** 用不上的活动：零售给的原因、差多少都留着，再加上去掉哪几个；只是不能一起用的那个不列进去 */
    @Test void aRefusedActivityKeepsTheReasonAndHowMuchIsMissing() {
        run(c -> {
            var small = Map.<String, Object>of("activityNo", "A1", "reason", "THRESHOLD_NOT_MET", "shortMinor", 1500L);
            var exclusive = Map.<String, Object>of("activityNo", "A2", "reason", "EXCLUSIVE");
            var said = new java.util.HashMap<>(small);
            said.put("unusable", List.of(small, exclusive));
            when(c.storeOrders().quote(any())).thenAnswer(call -> {
                IndustryStoreOrderPort.CreateCommand command = call.getArgument(0);
                if (command.benefit().activityNos().contains("A1"))
                    throw new BizDetailedException(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE, said);
                return new IndustryStoreOrderPort.Quote(4500, 4300, List.of());
            });
            for (var chosen : List.of(List.of("A1"), List.of("A1", "A2"))) {
                var expected = new java.util.HashMap<>(said);
                expected.put("unavailableActivityNos", List.of("A1"));
                assertThatThrownBy(() -> c.service().checkout("E", "A", "STAFF", "C1", "k" + chosen.size(),
                        new DiningCheckoutBenefit("M1", null, chosen, null), null))
                        .isInstanceOfSatisfying(BizDetailedException.class,
                                e -> assertThat(e.details()).isEqualTo(expected));
                assertThat(checkStatus(c)).isEqualTo("OPEN");
            }
        });
    }

    /** 改单重结：原单占的是活动最后一份名额，取消后活动也不恢复。店员看得到是哪个活动，去掉它再结，收款前就有新金额 */
    @Test void checkingOutAgainAfterTheActivityEndedNamesItAndWorksWithoutIt() {
        run(c -> {
            quoted(c, 4000, ACTIVITY);
            var both = new DiningCheckoutBenefit("M1", null, List.of("A1", "A2"), null);
            var first = c.service().checkout("E", "A", "STAFF", "C1", "k1", both, null);
            c.orderStatus().put(first.storeOrderNo(), "CANCELLED");
            c.service().recover(row(c, first.settlementNo()));
            // A1 已结束，A2 还能用
            var left = new Discount(Discount.ACTIVITY, "A2", "折扣", 200);
            when(c.storeOrders().quote(any())).thenAnswer(call -> {
                IndustryStoreOrderPort.CreateCommand command = call.getArgument(0);
                if (command.benefit().activityNos().contains("A1"))
                    throw BizException.of(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE);
                return new IndustryStoreOrderPort.Quote(4500, 4300, List.of(left));
            });
            assertThat(unavailable(() -> c.service().checkout("E", "A", "STAFF", "C1", "k2", both, null)))
                    .isEqualTo(List.of("A1"));
            assertThat(checkStatus(c)).isEqualTo("OPEN");
            var second = c.service().checkout("E", "A", "STAFF", "C1", "k3",
                    new DiningCheckoutBenefit("M1", null, List.of("A2"), null), null);
            assertThat(second.status()).isEqualTo("COLLECTING");
            assertThat(second.dueMinor()).isEqualTo(4300);
            assertThat(second.discounts()).containsExactly(left);
        });
    }

    /** 试算时还在，建单时名额被抢完：一样说得出是哪个；几个活动只是不能一起用时，不乱指 */
    @Test void aQuotaLostWhileCreatingIsNamedButAClashIsNot() {
        run(c -> {
            quoted(c, 4000, ACTIVITY);
            doThrow(BizException.of(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE)).when(c.storeOrders()).create(any());
            assertThat(unavailable(() -> c.service().checkout("E", "A", "STAFF", "C1", "k1",
                    new DiningCheckoutBenefit("M1", null, List.of("A1"), null), null))).isEqualTo(List.of("A1"));
            assertThat(checkStatus(c)).isEqualTo("OPEN");
            when(c.storeOrders().quote(any())).thenAnswer(call -> {
                IndustryStoreOrderPort.CreateCommand command = call.getArgument(0);
                if (command.benefit().activityNos().size() > 1)
                    throw BizException.of(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE);
                return new IndustryStoreOrderPort.Quote(4500, 4300, List.of());
            });
            assertThatThrownBy(() -> c.service().checkout("E", "A", "STAFF", "C1", "k2",
                    new DiningCheckoutBenefit("M1", null, List.of("A1", "A2"), null), null))
                    .isInstanceOf(BizException.class).isNotInstanceOf(BizDetailedException.class);
        });
    }

    // ------------------------------------------------------------------ 试算与应收核对（TDD-餐饮结帐折扣抹零与会员券 §3）

    /** 试算与接着的结帐同一个数；看一眼不锁桌、不建单、不留东西 */
    @Test void theQuoteMatchesCheckoutAndLeavesNothingBehind() {
        run(c -> {
            var plain = c.service().quote("E", "A", "STAFF", "C1", null);
            assertThat(plain).isEqualTo(new DiningCheckoutQuoteVO("C1", "CNY", 4800, 0, 300, 4500, List.of()));
            quoted(c, 4000, ACTIVITY, COUPON);
            var chosen = c.service().quote("E", "A", "STAFF", "C1", AUTO);
            assertThat(chosen).isEqualTo(
                    new DiningCheckoutQuoteVO("C1", "CNY", 4800, 0, 800, 4000, List.of(ACTIVITY, COUPON)));
            assertThat(checkStatus(c)).isEqualTo("OPEN");
            assertThat(c.settlements().selectCount(null)).isZero();
            verify(c.storeOrders(), never()).create(any());

            assertThat(c.service().checkout("E", "A", "STAFF", "C1", "k1", AUTO, DiningCheckoutConfirm.due(chosen.dueMinor())).dueMinor())
                    .isEqualTo(4000);
            assertThat(code(() -> c.service().quote("E", "A", "STAFF", "C1", null)))
                    .as("已经在收款").isEqualTo(ErrorCode.CONFLICT);
        });
    }

    /** 结帐会拒绝的，试算一样拒绝 */
    @Test void theQuoteRefusesWhatCheckoutWouldRefuse() {
        run(c -> {
            assertThat(code(() -> c.service().quote("E", "OTHER", "STAFF", "C1", null))).isEqualTo(ErrorCode.NOT_FOUND);
            when(c.storeOrders().quote(any())).thenThrow(BizException.of(ErrorCode.COUPON_NOT_APPLICABLE));
            assertThat(code(() -> c.service().quote("E", "A", "STAFF", "C1", AUTO)))
                    .isEqualTo(ErrorCode.COUPON_NOT_APPLICABLE);
            batch(c.f(), "B5", "C1", "PLACING", "O5", "S5");
            assertThat(code(() -> c.service().quote("E", "A", "STAFF", "C1", null))).isEqualTo(ErrorCode.CONFLICT);
        });
    }

    /** 店员看完试算后又变了价：不落结帐单、这桌退回用餐中；同一个键按新的应收再送就能结 */
    @Test void aChangedAmountIsNotCollectedWithoutAskingAgain() {
        run(c -> {
            assertThat(code(() -> c.service().checkout("E", "A", "STAFF", "C1", "k1", null, DiningCheckoutConfirm.due(4400))))
                    .isEqualTo(ErrorCode.PRICE_CHANGED);
            assertThat(c.settlements().selectCount(null)).isZero();
            assertThat(checkStatus(c)).isEqualTo("OPEN");
            verify(c.storeOrders(), never()).create(any());
            var view = c.service().checkout("E", "A", "STAFF", "C1", "k1", null, DiningCheckoutConfirm.due(4500));
            assertThat(view.dueMinor()).isEqualTo(4500);
            assertThat(c.service().checkout("E", "A", "STAFF", "C1", "k2", null, DiningCheckoutConfirm.due(4400)).settlementNo())
                    .as("已经在收的回原来那张").isEqualTo(view.settlementNo());
        });
        takeaway(t -> {
            assertThat(code(() -> t.service().checkoutBatch("E", "A", "STAFF", "B1", 0, "k1", null, DiningCheckoutConfirm.due(2900))))
                    .isEqualTo(ErrorCode.PRICE_CHANGED);
            assertThat(t.c().settlements().selectCount(null)).isZero();
            assertThat(t.service().checkoutBatch("E", "A", "STAFF", "B1", 0, "k1", null, DiningCheckoutConfirm.due(3000)).dueMinor())
                    .isEqualTo(3000);
        });
    }

    /** 服务费单独存进快照；收款中的帐单照快照，不跟着零售现在的数变。没有费用时快照与从前一样 */
    @Test void theFeeIsFrozenApartFromTheDiscountedDue() {
        run(c -> {
            doReturn(result("O1", "S1", "WAIT_PAY", 3200, null,
                    List.of(allocation("L1", 2, 2000), allocation("L2", 1, 1000)), null))
                    .when(c.roots()).getForStore(any(), anyString(), eq("O1"));
            quoted(c, 4200, ACTIVITY);
            var chosen = new DiningCheckoutBenefit("M1", null, List.of("A1"), null);
            assertThat(c.service().quote("E", "A", "STAFF", "C1", chosen)).isEqualTo(
                    new DiningCheckoutQuoteVO("C1", "CNY", 4800, 200, 800, 4200, List.of(ACTIVITY)));
            var view = c.service().checkout("E", "A", "STAFF", "C1", "k1", chosen, DiningCheckoutConfirm.due(4200));
            var frozen = new ObjectMapper().readTree(row(c, view.settlementNo()).getRequestSnapshot());
            assertThat(frozen.get("dueMinor").asLong()).isEqualTo(4200);
            assertThat(frozen.get("feeMinor").asLong()).isEqualTo(200);

            doReturn(result("O1", "S1", "WAIT_PAY", 3500, null,
                    List.of(allocation("L1", 2, 2000), allocation("L2", 1, 1000)), null))
                    .when(c.roots()).getForStore(any(), anyString(), eq("O1"));
            doReturn(new IndustryStoreOrderPort.View(view.storeOrderNo(), view.settlementNo(), "AWAITING_PAYMENT",
                    "CNY", 4200, 0)).when(c.storeOrders()).get("E", "A", view.storeOrderNo());
            var bill = bill(c);
            assertThat(List.of(bill.goodsMinor(), bill.feeMinor(), bill.discountMinor(), bill.payableMinor()))
                    .containsExactly(4800L, 200L, 800L, 4200L);
        });
        run(c -> assertThat(row(c, c.service().checkout("E", "A", "STAFF", "C1", "k1").settlementNo())
                .getRequestSnapshot()).doesNotContain("feeMinor"));
    }

    // ------------------------------------------------------------------ 人工折扣（TDD-餐饮结帐折扣抹零与会员券 §3）

    private static DiningCheckoutBenefit off(long minor) {
        return manual(new DiningManualDiscount("AMOUNT", minor, null, "等太久"));
    }

    private static DiningCheckoutBenefit rate(int payableRateBp) {
        return manual(new DiningManualDiscount("PERCENT", null, payableRateBp, "熟客"));
    }

    private static DiningCheckoutBenefit manual(DiningManualDiscount discount) {
        return new DiningCheckoutBenefit(null, null, null, null, discount);
    }

    /** 装上人工折扣；授权单 G1 认同一次结帐的重送，别的回无效 */
    private static ManagerGrantPort discounts(Context c) {
        var sql = c.sql();
        if (!sql.getConfiguration().hasMapper(OperationReceiptMapper.class)) {
            sql.getConfiguration().addMapper(OperationReceiptMapper.class);
            create(c.f(), FnbOperationReceipt.class);
        }
        var used = new AtomicReference<String>();
        var grants = mock(ManagerGrantPort.class);
        Answer<ManagerGrantPort.Approval> once = call -> {
            String by = call.getArgument(5);
            if (!"G1".equals(call.getArgument(2)) || !used.compareAndSet(null, by) && !by.equals(used.get()))
                throw BizException.of(ErrorCode.MANAGER_GRANT_INVALID);
            return new ManagerGrantPort.Approval("G1", "BOSS");
        };
        // 赠菜用不绑金额的那种，打折用绑了单号与减额的
        when(grants.consume(any(), any(), any(), any(), any(), any())).thenAnswer(once);
        when(grants.consumeFor(any(), any(), any(), any(), any(), any(), any(), anyLong())).thenAnswer(once);
        c.service().withManualDiscounts(new ManualDiscounts(() -> grants, sql.getMapper(OperationReceiptMapper.class),
                new ObjectMapper(), Clock.systemUTC()));
        return grants;
    }

    private static void fee200(Context c) {
        doReturn(result("O1", "S1", "WAIT_PAY", 3200, null,
                List.of(allocation("L1", 2, 2000), allocation("L2", 1, 1000)), null))
                .when(c.roots()).getForStore(any(), anyString(), eq("O1"));
    }

    /** 只减菜钱，服务费照收；活动先减，折扣在后；零售建单带着折后的应收去核对 */
    @Test void aManualDiscountReducesDishesAfterActivitiesButNotTheFee() {
        run(c -> {
            discounts(c);
            fee200(c);
            // 菜 4800、批次原有差额 300、服务费 200：菜钱 4500 打九折减 450
            assertThat(c.service().quote("E", "A", "STAFF", "C1", rate(9000))).isEqualTo(new DiningCheckoutQuoteVO("C1",
                    "CNY", 4800, 200, 750, 4250, List.of(new Discount("MANUAL", null, "熟客", 450))));
            assertThat(c.service().quote("E", "A", "STAFF", "C1", off(700)).dueMinor()).isEqualTo(4000);

            quoted(c, 4300, ACTIVITY);
            var chosen = new DiningCheckoutBenefit("M1", null, List.of("A1"), null,
                    new DiningManualDiscount("PERCENT", null, 9000, "熟客"));
            var view = c.service().checkout("E", "A", "STAFF", "C1", "k1", chosen, DiningCheckoutConfirm.due(3890));
            assertThat(view.dueMinor()).as("(4300 − 200) × 0.9 + 200").isEqualTo(3890);
            assertThat(view.discounts()).containsExactly(ACTIVITY, new Discount("MANUAL", null, "熟客", 410));
            var command = ArgumentCaptor.forClass(IndustryStoreOrderPort.CreateCommand.class);
            verify(c.storeOrders()).create(command.capture());
            assertThat(command.getValue().discountMinor()).as("批次原有 300 加人工 410").isEqualTo(710);
            assertThat(command.getValue().benefit().expectedTotalMinor()).isEqualTo(3890);

            var log = c.f().sql().queryForMap("SELECT * FROM fnb_operation_receipt");
            assertThat(log).containsEntry("OBJECT_TYPE", "CHECK").containsEntry("OBJECT_NO", "C1")
                    .containsEntry("ACTION", ManualDiscounts.ACTION).containsEntry("REASON", "熟客")
                    .containsEntry("OPERATOR_NO", "STAFF");
            assertThat(c.service().checkout("E", "A", "STAFF", "C1", "k2", chosen, null).settlementNo())
                    .isEqualTo(view.settlementNo());
            assertThat(code(() -> c.service().checkout("E", "A", "STAFF", "C1", "k3", rate(8000), null)))
                    .as("换折扣要先取消收款").isEqualTo(ErrorCode.CONFLICT);
        });
    }

    /** 折扣挂在帐单上，时间与帐单的其他操作记录一样是本机时间；减了多少存成整桌记录认的字段 */
    @Test void aDiscountIsLoggedAtTheLocalTimeOtherCheckActionsUse() {
        var zone = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Taipei"));
        // H2 把时区缓存在进程里，不清会带到后面的测试类
        DateTimeUtils.resetCalendar();
        try {
            run(c -> {
                discounts(c);
                var before = LocalDateTime.now().minusMinutes(1);
                c.service().checkout("E", "A", "STAFF", "C1", "k1", off(450), null);
                var log = c.f().sql().queryForMap("SELECT CAST(created_at AS VARCHAR) AS at,result_json"
                        + " FROM fnb_operation_receipt");
                assertThat(LocalDateTime.parse(String.valueOf(log.get("AT")).replace(' ', 'T')))
                        .isBetween(before, LocalDateTime.now().plusMinutes(1));
                assertThat(String.valueOf(log.get("RESULT_JSON"))).contains("\"discountMinor\":450",
                        "\"currency\":\"CNY\"");
            });
        } finally {
            TimeZone.setDefault(zone);
            // H2 把时区缓存在进程里，不清会带到后面的测试类
            DateTimeUtils.resetCalendar();
        }
    }

    /** 台币的减额向下取到整元，与零售柜台一样 */
    @Test void aTaiwanDiscountLandsOnWholeDollars() {
        run(c -> {
            discounts(c);
            c.service().withCashStep(currency -> 100);
            assertThat(c.service().quote("E", "A", "STAFF", "C1", rate(8500)).dueMinor())
                    .as("4500 × 15% = 675，减 600").isEqualTo(3900);
            assertThat(c.service().checkout("E", "A", "STAFF", "C1", "k1", off(450), null).dueMinor()).isEqualTo(4100);
        });
    }

    /** 至少收 1 元；不能减过菜钱；不能和券一起用。都不留下结帐单，这桌退回用餐中 */
    @Test void aDiscountThatBreaksTheRulesIsRefused() {
        run(c -> {
            discounts(c);
            assertThat(c.service().quote("E", "A", "STAFF", "C1", off(4400)).dueMinor()).isEqualTo(100);
            for (var bad : List.of(off(4401), off(9000), rate(0)))
                assertThat(code(() -> c.service().checkout("E", "A", "STAFF", "C1", "k1", bad, null)))
                        .isEqualTo(ErrorCode.STORE_ORDER_TOTAL_INVALID);
            var withCoupon = new DiningCheckoutBenefit("M1", null, null, "CP-1", off(100).manual());
            assertThat(code(() -> c.service().quote("E", "A", "STAFF", "C1", withCoupon)))
                    .isEqualTo(ErrorCode.BAD_REQUEST);
            fee200(c);
            assertThat(code(() -> c.service().quote("E", "A", "STAFF", "C1", off(4600))))
                    .as("服务费不能拿来抵").isEqualTo(ErrorCode.STORE_ORDER_TOTAL_INVALID);
            assertThat(c.settlements().selectCount(null)).isZero();
            assertThat(checkStatus(c)).isEqualTo("OPEN");
        });
    }

    /** 授权单：试算、应收对不上都不核销；核销后记下店长；同一次结帐重送还认，换一次就不认 */
    @Test void theManagerGrantIsSpentOnlyOnAnAgreedCheckout() {
        run(c -> {
            var grants = discounts(c);
            c.service().quote("E", "A", "STAFF", "C1", off(500));
            assertThat(code(() -> c.service().checkout("E", "A", "STAFF", "C1", "k1", off(500),
                    new DiningCheckoutConfirm(3999L, "G1", "CLERK")))).isEqualTo(ErrorCode.PRICE_CHANGED);
            verify(grants, never()).consumeFor(any(), any(), any(), any(), any(), any(), any(), anyLong());
            assertThat(code(() -> c.service().checkout("E", "A", "STAFF", "C1", "k1", off(500),
                    new DiningCheckoutConfirm(null, "G2", "CLERK")))).isEqualTo(ErrorCode.MANAGER_GRANT_INVALID);
            assertThat(checkStatus(c)).isEqualTo("OPEN");

            var confirm = new DiningCheckoutConfirm(4000L, "G1", "CLERK");
            var view = c.service().checkout("E", "A", "STAFF", "C1", "k1", off(500), confirm);
            verify(grants).consumeFor(eq("E"), eq("A"), eq("G1"), eq("biz:order:reprice"), eq("CLERK"), anyString(),
                    eq("C1"), eq(500L));
            assertThat(row(c, view.settlementNo()).getRequestSnapshot()).contains("BOSS", "G1", "等太久");
            assertThat(c.f().sql().queryForObject("SELECT result_json FROM fnb_operation_receipt", String.class))
                    .contains("BOSS");
            assertThat(c.service().checkout("E", "A", "STAFF", "C1", "k1", off(500), confirm).settlementNo())
                    .as("重送").isEqualTo(view.settlementNo());

            c.orderStatus().put(view.storeOrderNo(), "CANCELLED");
            c.service().recover(row(c, view.settlementNo()));
            assertThat(code(() -> c.service().checkout("E", "A", "STAFF", "C1", "k2", off(500), confirm)))
                    .as("取消后再打折要重新授权").isEqualTo(ErrorCode.MANAGER_GRANT_INVALID);
        });
    }

    /** 建门店订单时断了：轮询照快照补建，不重新算、不再要授权，操作记录只有一条 */
    @Test void recoveryReplaysTheFrozenDiscount() {
        run(c -> {
            var grants = discounts(c);
            c.failCreate().set(true);
            assertThatThrownBy(() -> c.service().checkout("E", "A", "STAFF", "C1", "k1", rate(9000),
                    new DiningCheckoutConfirm(null, "G1", "CLERK"))).isInstanceOf(BizException.class);
            var frozen = c.settlements().selectOne(
                    Wrappers.<FnbSettlement>lambdaQuery().eq(FnbSettlement::getQuoteRef, "CHECK:C1"));
            c.failCreate().set(false);
            var view = c.service().recover(frozen);
            assertThat(view.status()).isEqualTo("COLLECTING");
            assertThat(view.dueMinor()).isEqualTo(4050);
            c.service().recover(row(c, view.settlementNo()));
            verify(grants, times(1)).consumeFor(any(), any(), any(), any(), any(), any(), any(), anyLong());
            assertThat(c.f().sql().queryForObject("SELECT COUNT(*) FROM fnb_operation_receipt", Long.class)).isOne();
        });
    }

    /** 拆成两桌：折扣只减在打折的那一桌，别桌照原来的收 */
    @Test void aDiscountStaysOnTheTableThatGotIt() {
        run(c -> {
            discounts(c);
            secondCheck(c);
            moveLine(c, "B1", "FL2", "C2");
            assertThat(c.service().checkout("E", "A", "STAFF", "C1", "a", rate(8000), null).dueMinor()).isEqualTo(2800);
            assertThat(c.service().quote("E", "A", "STAFF", "C2", null).dueMinor()).isEqualTo(1000);
            assertThat(c.service().checkout("E", "A", "STAFF", "C2", "b", off(100), null).dueMinor()).isEqualTo(900);
        });
    }

    /** 外带没有帐单号，授权单绑的是批次号；减额是活动之后人工那一笔，不含活动减的 */
    @Test void aTakeawayGrantIsBoundToTheBatchAndTheManualPart() {
        takeaway(t -> {
            var grants = discounts(t.c());
            quoted(t.c(), 2600, ACTIVITY);
            var chosen = new DiningCheckoutBenefit("M1", null, List.of("A1"), null,
                    new DiningManualDiscount("PERCENT", null, 9000, "熟客"));
            assertThat(t.service().checkoutBatch("E", "A", "STAFF", "B1", 0, "k1", chosen,
                    new DiningCheckoutConfirm(2340L, "G1", "CLERK")).dueMinor()).isEqualTo(2340);
            verify(grants).consumeFor(eq("E"), eq("A"), eq("G1"), eq("biz:order:reprice"), eq("CLERK"), anyString(),
                    eq("B1"), eq(260L));
        });
    }

    /** 外带的试算与接着的结帐同一个数；看一眼不锁批次、不占授权单、不留东西；结帐会拒绝的一样拒绝 */
    @Test void aTakeawayQuoteMatchesItsCheckoutAndLeavesNothingBehind() {
        takeaway(t -> {
            var c = t.c();
            var grants = discounts(c);
            assertThat(t.service().quoteBatch("E", "A", "STAFF", "B1", 0, null)).isEqualTo(
                    new DiningCheckoutQuoteVO(null, "B1", "CNY", 3000, 0, 0, 3000, List.of(), null));
            quoted(c, 2600, ACTIVITY);
            var chosen = new DiningCheckoutBenefit("M1", null, List.of("A1"), null,
                    new DiningManualDiscount("PERCENT", null, 9000, "熟客"));
            var trial = t.service().quoteBatch("E", "A", "STAFF", "B1", 0, chosen);
            assertThat(trial).isEqualTo(new DiningCheckoutQuoteVO(null, "B1", "CNY", 3000, 0, 660, 2340,
                    List.of(ACTIVITY, new Discount("MANUAL", null, "熟客", 260)), null));

            assertThat(code(() -> t.service().quoteBatch("E", "OTHER", "STAFF", "B1", 0, null)))
                    .as("别家门店").isEqualTo(ErrorCode.NOT_FOUND);
            assertThat(code(() -> t.service().quoteBatch("OTHER", "A", "STAFF", "B1", 0, null)))
                    .as("别的商家").isEqualTo(ErrorCode.NOT_FOUND);
            assertThat(code(() -> t.service().quoteBatch("E", "A", "STAFF", "B2", 0, null)))
                    .as("堂食批次").isEqualTo(ErrorCode.CONFLICT);
            assertThat(code(() -> t.service().quoteBatch("E", "A", "STAFF", "B1", 9, null)))
                    .as("页面过期").isEqualTo(ErrorCode.CONFLICT);
            assertThat(c.settlements().selectCount(null)).isZero();
            assertThat(c.f().sql().queryForObject("SELECT COUNT(*) FROM fnb_operation_receipt", Long.class)).isZero();
            assertThat(t.batch().getVersion()).isZero();
            verify(c.storeOrders(), never()).create(any());
            verify(grants, never()).consumeFor(any(), any(), any(), any(), any(), any(), any(), anyLong());

            var view = t.service().checkoutBatch("E", "A", "STAFF", "B1", 0, "k1", chosen,
                    DiningCheckoutConfirm.due(trial.dueMinor()));
            assertThat(view.dueMinor()).isEqualTo(trial.dueMinor());
            assertThat(view.discounts()).isEqualTo(trial.discounts());
            assertThat(code(() -> t.service().quoteBatch("E", "A", "STAFF", "B1", 0, null)))
                    .as("已经在收款").isEqualTo(ErrorCode.CONFLICT);
        });
    }

    /** 后付外带按批次结帐也能打折，记在这一批上 */
    @Test void aTakeawayCanBeDiscounted() {
        takeaway(t -> {
            discounts(t.c());
            assertThat(t.service().checkoutBatch("E", "A", "STAFF", "B1", 0, "k1", rate(9000),
                    DiningCheckoutConfirm.due(2700)).dueMinor()).isEqualTo(2700);
            assertThat(t.c().f().sql().queryForMap("SELECT object_type,object_no FROM fnb_operation_receipt"))
                    .containsEntry("OBJECT_TYPE", "ORDER_BATCH").containsEntry("OBJECT_NO", "B1");
        });
    }

    // ------------------------------------------------------------------ 整桌帐单（TDD-餐饮整桌帐单）

    private static TableBillVO bill(Context c) {
        return c.service().bill("E", "A", "C1", goods -> Map.of());
    }

    /** 和店员结帐同一个数；收款前是预估，开始收款后以门店订单为准；看帐单不留下任何东西 */
    @Test void theCustomerBillMatchesCheckoutAndLeavesNothingBehind() {
        run(c -> {
            batch(c.f(), "B4", "C1", "PLACING", "O4", "S4");
            var open = bill(c);
            assertThat(open.status()).isEqualTo("OPEN");
            assertThat(open.estimated()).isTrue();
            assertThat(open.pendingBatches()).isEqualTo(1);
            // B3 已单独付清不列；全退的 L4 列出、金额 0
            assertThat(open.batches()).extracting(TableBillVO.BatchVO::batchNo).containsExactly("B1", "B2");
            assertThat(open.batches().get(1).lines()).extracting(l -> l.lineNo() + ":" + l.amountMinor())
                    .containsExactly("FL3:1800", "FL4:0");
            assertThat(List.of(open.goodsMinor(), open.discountMinor(), open.feeMinor(), open.payableMinor(),
                    open.paidMinor(), open.dueMinor())).containsExactly(4800L, 300L, 0L, 4500L, 0L, 4500L);
            assertThat(c.settlements().selectCount(null)).isZero();
            assertThat(checkStatus(c)).isEqualTo("OPEN");
            verify(c.storeOrders(), never()).create(any());
            verify(c.storeOrders(), never()).quote(any());

            c.f().sql().update("DELETE FROM fnb_order_batch WHERE batch_no='B4'");
            quoted(c, 4000, ACTIVITY);
            var checkout = c.service().checkout("E", "A", "STAFF", "C1", "k1",
                    new DiningCheckoutBenefit("M1", null, List.of("A1"), null), null);
            assertThat(open.payableMinor()).isEqualTo(4500);
            doReturn(new IndustryStoreOrderPort.View(checkout.storeOrderNo(), checkout.settlementNo(),
                    "AWAITING_PAYMENT", "CNY", 4000, 1000)).when(c.storeOrders()).get("E", "A", checkout.storeOrderNo());
            var collecting = bill(c);
            assertThat(collecting.status()).isEqualTo("COLLECTING");
            assertThat(collecting.estimated()).isFalse();
            assertThat(List.of(collecting.discountMinor(), collecting.payableMinor(), collecting.paidMinor(),
                    collecting.dueMinor())).containsExactly(800L, checkout.dueMinor(), 1000L, 3000L);
        });
    }

    // ------------------------------------------------------------------ 拆菜、移批（TDD-餐饮拆菜移批后的结帐）

    private static void secondCheck(Context c) {
        c.f().sql().update("DELETE FROM fnb_order_batch WHERE batch_no='B9'");
        c.f().sql().update("INSERT INTO fnb_check(entity_no,check_no,store_no,status,pay_mode) VALUES('E','C2','A','OPEN','POSTPAY')");
    }

    private static void moveLine(Context c, String batch, String line, String check) {
        c.f().sql().update("INSERT INTO fnb_check_line_membership(entity_no,batch_no,active_line_no,check_no) VALUES('E',?,?,?)",
                batch, line, check);
    }

    private static void returnTables(Context c) {
        var sql = c.sql();
        for (var type : List.of(ReturnMapper.class, ReturnItemMapper.class, OrderComponentMapper.class))
            if (!sql.getConfiguration().hasMapper(type)) sql.getConfiguration().addMapper(type);
        for (var type : List.of(FnbReturn.class, FnbReturnItem.class, FnbOrderComponent.class)) create(c.f(), type);
        c.service().withReturns(sql.getMapper(OrderComponentMapper.class), sql.getMapper(ReturnMapper.class),
                sql.getMapper(ReturnItemMapper.class));
    }

    /** 两桌的顾客帐单、店员待收、结帐金额逐桌相同，合计等于两批的应收；一批在两桌各记一条明细。 */
    private static void bothTables(Context c, long first, long second) {
        var tender = new DiningTenderServiceImpl(c.service());
        long total = 0;
        for (var check : Map.of("C1", first, "C2", second).entrySet()) {
            String no = check.getKey();
            assertThat(c.service().bill("E", "A", no, goods -> Map.of()).payableMinor()).as(no).isEqualTo(check.getValue());
            assertThat(tender.staffTender("E", "A", "STAFF", no).dueMinor()).as(no).isEqualTo(check.getValue());
            var view = c.service().checkout("E", "A", "STAFF", no, "split-" + no);
            assertThat(view.dueMinor()).as(no).isEqualTo(check.getValue());
            assertThat(c.f().sql().queryForObject("SELECT SUM(due_amount) FROM fnb_settlement_item WHERE settlement_no=?"
                    + " AND check_no=?", Long.class, view.settlementNo(), no)).isEqualTo(check.getValue());
            total += view.dueMinor();
        }
        assertThat(total).isEqualTo(4500);
    }

    @Test void aMovedBatchIsBilledOnlyAtItsNewTable() {
        run(c -> {
            secondCheck(c);
            // 移过去又移走的旧归属不算
            c.f().sql().update("INSERT INTO fnb_check_batch_membership(entity_no,batch_no,check_no,detached_at) "
                    + "VALUES('E','B1','C7',CURRENT_TIMESTAMP(3)),('E','B1','C2',NULL)");
            assertThat(c.service().bill("E", "A", "C1", goods -> Map.of()).batches())
                    .extracting(TableBillVO.BatchVO::batchNo).containsExactly("B2");
            bothTables(c, 1500, 3000);
        });
    }

    @Test void aSplitBatchIsBilledDishByDish() {
        run(c -> {
            secondCheck(c);
            moveLine(c, "B1", "FL2", "C2");
            assertThat(c.service().bill("E", "A", "C2", goods -> Map.of()).batches().getFirst().lines())
                    .extracting(TableBillVO.LineVO::lineNo).containsExactly("FL2");
            bothTables(c, 3500, 1000);
            assertThat(c.f().sql().queryForList("SELECT scope_key FROM fnb_settlement_item WHERE scope_key LIKE '%:B1' "
                    + "ORDER BY scope_key", String.class)).containsExactly("CHECK:C1:B1", "CHECK:C2:B1");
        });
    }

    /** 批次级的费用或优惠除不尽时，两桌加起来也一分不差；整批退光只剩费用时只有一桌收。 */
    @Test void batchLevelDifferencesAreSharedWithoutLosingACent() {
        record Case(long receivable, long first, long second) { }
        // L1 2000、L2 1000：差额 -100 → 截尾后 L1 -66、L2 -34；差额 +100 → 66、34
        for (var example : List.of(new Case(2900, 1934, 966), new Case(3100, 2066, 1034))) run(c -> {
            secondCheck(c);
            moveLine(c, "B1", "FL2", "C2");
            doReturn(result("O1", "S1", "WAIT_PAY", example.receivable(), null,
                    List.of(allocation("L1", 2, 2000), allocation("L2", 1, 1000)), null))
                    .when(c.roots()).getForStore(any(), anyString(), eq("O1"));
            assertThat(c.service().checkout("E", "A", "STAFF", "C1", "a").dueMinor()).isEqualTo(1500 + example.first());
            assertThat(c.service().checkout("E", "A", "STAFF", "C2", "b").dueMinor()).isEqualTo(example.second());
        });
        run(c -> {
            secondCheck(c);
            moveLine(c, "B1", "FL2", "C2");
            doReturn(result("O1", "S1", "WAIT_PAY", 3000, 100L,
                    List.of(allocation("L1", 2, 2000), allocation("L2", 1, 1000)),
                    List.of(allocation("L1", 0, 0), allocation("L2", 0, 0))))
                    .when(c.roots()).getForStore(any(), anyString(), eq("O1"));
            assertThat(c.service().bill("E", "A", "C1", goods -> Map.of()).payableMinor()).isEqualTo(1600);
            assertThat(c.service().bill("E", "A", "C2", goods -> Map.of()).payableMinor()).isZero();
        });
    }

    /** 期望值是换公共组件之前的真实输出：台币优惠按整元分、末尾 0 元的菜分不到、菜退光只剩费用归第一道菜那桌 */
    @Test void batchLevelDifferencesKeepTheSharesTheyAlwaysHad() {
        record Case(long step, long receivable, long l1, long l2, long first, long second) { }
        for (var example : List.of(
                new Case(100, 2700, 2000, 1000, 1800, 900),
                new Case(100, 3200, 2000, 1000, 2100, 1100),
                new Case(100, 2900, 2000, 1000, 2000, 900),
                new Case(1, 2101, 2000, 0, 2101, 0),
                new Case(1, 3101, 0, 3000, 0, 3101),
                new Case(1, 77, 0, 0, 77, 0))) run(c -> {
            c.service().withCashStep(currency -> example.step());
            secondCheck(c);
            moveLine(c, "B1", "FL2", "C2");
            doReturn(result("O1", "S1", "WAIT_PAY", example.receivable(), null,
                    List.of(allocation("L1", 2, example.l1()), allocation("L2", 1, example.l2())), null))
                    .when(c.roots()).getForStore(any(), anyString(), eq("O1"));
            assertThat(List.of(c.service().bill("E", "A", "C1", goods -> Map.of()).payableMinor(),
                    c.service().bill("E", "A", "C2", goods -> Map.of()).payableMinor())).as(example.toString())
                    .containsExactly(1500 + example.first(), example.second());
        });
    }

    /** 台币收不了角分：拆到两桌的费用按整元分，合计仍等于应收；整桌带零头时减掉零头，各处看到的是同一个数 */
    @Test void taiwanBillsLandOnWholeDollars() {
        run(c -> {
            c.service().withCashStep(currency -> 100);
            secondCheck(c);
            moveLine(c, "B1", "FL2", "C2");
            doReturn(result("O1", "S1", "WAIT_PAY", 3100, null,
                    List.of(allocation("L1", 2, 2000), allocation("L2", 1, 1000)), null))
                    .when(c.roots()).getForStore(any(), anyString(), eq("O1"));
            doReturn(result("O2", "S2", "WAIT_PAY", 1500, null, List.of(allocation("L3", 1, 1500)), null))
                    .when(c.roots()).getForStore(any(), anyString(), eq("O2"));
            bothDue(c, 3500, 1100);
        });
        run(c -> {
            c.service().withCashStep(currency -> 100);
            doReturn(result("O2", "S2", "WAIT_PAY", 1550, null, List.of(allocation("L3", 1, 1500)), null))
                    .when(c.roots()).getForStore(any(), anyString(), eq("O2"));
            assertThat(new DiningTenderServiceImpl(c.service()).staffTender("E", "A", "STAFF", "C1").dueMinor())
                    .isEqualTo(4500);
            var bill = c.service().bill("E", "A", "C1", goods -> Map.of());
            assertThat(bill.payableMinor()).isEqualTo(4500);
            assertThat(c.service().checkout("E", "A", "STAFF", "C1", "a").dueMinor()).isEqualTo(4500);
        });
    }

    private static void bothDue(Context c, long first, long second) {
        for (var check : Map.of("C1", first, "C2", second).entrySet()) {
            assertThat(c.service().bill("E", "A", check.getKey(), goods -> Map.of()).payableMinor())
                    .isEqualTo(check.getValue());
            assertThat(c.service().checkout("E", "A", "STAFF", check.getKey(), "k" + check.getKey()).dueMinor())
                    .isEqualTo(check.getValue());
        }
    }

    /** 一桌付清后另一桌又退了菜：剩下多少收多少，两桌合计仍等于这批的应收 */
    @Test void theSecondTablePaysWhatIsLeftAfterTheFirstPaid() {
        run(c -> {
            secondCheck(c);
            moveLine(c, "B1", "FL2", "C2");
            var ordered = List.of(allocation("L1", 2, 2000), allocation("L2", 1, 1000));
            doReturn(result("O1", "S1", "WAIT_PAY", 3100, null, ordered, null))
                    .when(c.roots()).getForStore(any(), anyString(), eq("O1"));
            var first = c.service().checkout("E", "A", "STAFF", "C1", "a");
            assertThat(first.dueMinor()).isEqualTo(1500 + 2066);
            c.f().sql().update("UPDATE fnb_settlement SET status='SETTLED' WHERE settlement_no=?", first.settlementNo());
            doReturn(result("O1", "S1", "WAIT_PAY", 3100, 2600L, ordered,
                    List.of(allocation("L1", 2, 2000), allocation("L2", 1, 500))))
                    .when(c.roots()).getForStore(any(), anyString(), eq("O1"));
            assertThat(c.service().bill("E", "A", "C2", goods -> Map.of()).payableMinor()).isEqualTo(2600 - 2066);
            assertThat(c.service().checkout("E", "A", "STAFF", "C2", "b").dueMinor()).isEqualTo(2600 - 2066);
        });
    }

    /** 退菜没批完只挡那道菜所在的桌；说不清退哪道的两桌都挡。 */
    @Test void aPendingReturnBlocksOnlyTheTableHoldingThatDish() {
        run(c -> {
            returnTables(c);
            secondCheck(c);
            moveLine(c, "B1", "FL2", "C2");
            c.f().sql().update("INSERT INTO fnb_return(entity_no,return_no,store_no,batch_no,status) "
                    + "VALUES('E','R1','A','B1','BUSINESS_REQUESTED')");
            assertThat(code(() -> c.service().checkout("E", "A", "STAFF", "C1", "a"))).isEqualTo(ErrorCode.FOOD_RETURN_PENDING);
            c.f().sql().update("INSERT INTO fnb_return_item(entity_no,return_item_no,return_no,food_line_no,qty) "
                    + "VALUES('E','RI1','R1','FL2',1)");
            assertThat(code(() -> c.service().checkout("E", "A", "STAFF", "C2", "b"))).isEqualTo(ErrorCode.FOOD_RETURN_PENDING);
            assertThat(c.service().checkout("E", "A", "STAFF", "C1", "a2").dueMinor()).isEqualTo(3500);
        });
    }

    /** 帐单关了就看不到，不会漏给下一桌客人 */
    @Test void aClosedCheckHasNoBill() {
        run(c -> {
            c.f().sql().update("UPDATE fnb_check SET status='CLOSED' WHERE check_no='C1'");
            assertThat(code(() -> bill(c))).isEqualTo(ErrorCode.NOT_FOUND);
        });
    }

    // ------------------------------------------------------------------ 这批收清没有（TDD-餐饮后付批次零售订单收尾 §3）

    private static final Predicate<String> NOT_PAID = order -> false;

    private static IndustryBatchCollectionPort collections(Context c) {
        var sql = c.sql();
        if (!sql.getConfiguration().hasMapper(OperationReceiptMapper.class)) {
            sql.getConfiguration().addMapper(OperationReceiptMapper.class);
            create(c.f(), FnbOperationReceipt.class);
        }
        for (var type : List.of(ReturnMapper.class, ReturnItemMapper.class, OrderComponentMapper.class))
            if (!sql.getConfiguration().hasMapper(type)) sql.getConfiguration().addMapper(type);
        var lines = sql.getMapper(OrderLineMapper.class);
        return new IndustryBatchCollectionPortImpl(sql.getMapper(OrderBatchMapper.class), lines, c.checks(),
                sql.getMapper(OperationReceiptMapper.class), c.settlements(), sql.getMapper(SettlementItemMapper.class),
                new UnbilledBatchReceivable(lines, sql.getMapper(OrderComponentMapper.class),
                        sql.getMapper(ReturnMapper.class), sql.getMapper(ReturnItemMapper.class), new ObjectMapper()),
                new ObjectMapper());
    }

    private static Batch collection(Context c, String batch) {
        return collections(c).collections("E", "A", List.of(batch)).getFirst();
    }

    private static List<Status> statuses(Batch batch) {
        return batch.shares().stream().map(Share::status).toList();
    }

    private static void settle(Context c, String check) {
        c.f().sql().update("UPDATE fnb_settlement SET status='SETTLED' WHERE quote_ref=?", "CHECK:" + check);
    }

    /** 拆到两桌：一桌付清只算那一份，两桌都付清才算收完；零售先知道付清时不用等餐饮 */
    @Test void aSplitBatchCountsOnlyWhatEachTablePaid() {
        run(c -> {
            secondCheck(c);
            moveLine(c, "B1", "FL2", "C2");
            assertThat(statuses(collection(c, "B1"))).containsExactlyInAnyOrder(Status.OPEN, Status.OPEN);

            String order = c.service().checkout("E", "A", "STAFF", "C1", "a").storeOrderNo();
            assertThat(collection(c, "B1").collectedMinor(NOT_PAID)).isZero();
            assertThat(collection(c, "B1").collectedMinor(order::equals)).isEqualTo(2000);
            settle(c, "C1");
            assertThat(collection(c, "B1").collectedMinor(NOT_PAID)).isEqualTo(2000);
            assertThat(collection(c, "B1").concluded(NOT_PAID)).as("另一桌还没付").isFalse();
            assertThat(collection(c, "B2").concluded(NOT_PAID)).isTrue();

            c.service().checkout("E", "A", "STAFF", "C2", "b");
            settle(c, "C2");
            assertThat(collection(c, "B1").collectedMinor(NOT_PAID)).isEqualTo(3000);
            assertThat(collection(c, "B1").concluded(NOT_PAID)).isTrue();
        });
    }

    /** 整单优惠按各批应收分摊，除不尽也一分不差 */
    @Test void aTableDiscountIsSharedAcrossItsBatches() {
        run(c -> {
            quoted(c, 4000, new Discount(Discount.ACTIVITY, "ACT1", "满减", 500));
            c.service().checkout("E", "A", "STAFF", "C1", "a",
                    new DiningCheckoutBenefit(null, "EXPLICIT", List.of("ACT1"), null), null);
            settle(c, "C1");
            assertThat(collection(c, "B1").collectedMinor(NOT_PAID)).isEqualTo(2666);
            assertThat(collection(c, "B2").collectedMinor(NOT_PAID)).isEqualTo(1334);
        });
    }

    /** 整桌附加费不属于哪一批：各批只算菜钱，不然成交会大于这批的应收；折扣照样只摊菜钱 */
    @Test void tableFeesAreNotCountedAsWhatABatchCollected() {
        run(c -> {
            withFees(c, RETAIL_FEES);
            bindFee(c, "SVC", Kind.SERVICE, null, true);
            bindFee(c, "TEA", Kind.TEA, null, true);
            assertThat(c.service().checkout("E", "A", "STAFF", "C1", "a").dueMinor()).isEqualTo(4500 + 480 + 300);
            settle(c, "C1");
            assertThat(collection(c, "B1").collectedMinor(NOT_PAID)).isEqualTo(3000);
            assertThat(collection(c, "B2").collectedMinor(NOT_PAID)).isEqualTo(1500);
        });
        run(c -> {
            withFees(c, RETAIL_FEES);
            bindFee(c, "SVC", Kind.SERVICE, null, true);
            quoted(c, 4480, new Discount(Discount.ACTIVITY, "ACT1", "满减", 500));
            assertThat(c.service().checkout("E", "A", "STAFF", "C1", "a",
                    new DiningCheckoutBenefit(null, "EXPLICIT", List.of("ACT1"), null), null).dueMinor()).isEqualTo(4480);
            settle(c, "C1");
            assertThat(collection(c, "B1").collectedMinor(NOT_PAID)).isEqualTo(2666);
            assertThat(collection(c, "B2").collectedMinor(NOT_PAID)).isEqualTo(1334);
        });
    }

    /** 作废时没收的钱记坏帐、没有欠款收掉的桌、已关但查不到谁收的，都不算成交；最后一种也不当成收完 */
    @Test void aTableWithoutABillIsNeverATrade() {
        run(c -> {
            var db = c.f().sql();
            collections(c);
            db.update("UPDATE fnb_check SET status='CLOSED' WHERE check_no='C1'");
            assertThat(statuses(collection(c, "B1"))).containsExactly(Status.OPEN);
            db.update("UPDATE fnb_check SET status='VOIDED' WHERE check_no='C1'");
            assertThat(statuses(collection(c, "B1"))).containsExactly(Status.NOTHING_DUE);
            db.update("INSERT INTO fnb_operation_receipt(entity_no,object_type,object_no,action,result_json) "
                    + "VALUES('E','CHECK','C1','CANCEL','{\"unpaidMinor\":4500,\"currency\":\"CNY\"}')");
            var lost = collection(c, "B1");
            assertThat(statuses(lost)).containsExactly(Status.WRITTEN_OFF);
            assertThat(lost.collectedMinor(order -> true)).isZero();
            assertThat(lost.concluded(NOT_PAID)).isTrue();
        });
    }

    /** 结帐时在桌上但已全退光的批次没有应收；结帐后才加的批次不能算在前一张结帐单里 */
    @Test void aBillAnswersOnlyForTheBatchesItSaw() {
        run(c -> {
            doReturn(result("O2", "S2", "WAIT_PAY", 2600L, 0L, List.of(allocation("L3", 1, 1800), allocation("L4", 1, 800)),
                    List.of(allocation("L3", 0, 0), allocation("L4", 0, 0))))
                    .when(c.roots()).getForStore(any(), anyString(), eq("O2"));
            c.service().checkout("E", "A", "STAFF", "C1", "a");
            settle(c, "C1");
            assertThat(collection(c, "B2").collectedMinor(NOT_PAID)).isZero();
            assertThat(collection(c, "B2").concluded(NOT_PAID)).isTrue();
            batch(c.f(), "B4", "C1", "ACCEPTED", "O4", "S4");
            line(c.f(), "B4", "L8", "SKU8");
            assertThat(statuses(collection(c, "B4"))).containsExactly(Status.OPEN);
        });
    }

    /** 后付外带也答得出：没收、收款中、收清、作废各是什么，不当成「不认得」 */
    @Test void aTakeawayAnswersWhetherItWasCollectedOrWrittenOff() {
        takeaway(t -> {
            assertThat(statuses(collection(t.c(), "B1"))).containsExactly(Status.OPEN);
            assertThat(collection(t.c(), "B1").concluded(NOT_PAID)).isFalse();
            var bill = t.service().checkoutBatch("E", "A", "STAFF", "B1", 0, "k1", null, null);
            assertThat(statuses(collection(t.c(), "B1"))).containsExactly(Status.COLLECTING);
            assertThat(collection(t.c(), "B1").collectedMinor(bill.storeOrderNo()::equals)).isEqualTo(3000);
            t.c().f().sql().update("UPDATE fnb_settlement SET status='SETTLED' WHERE quote_ref='BATCH:B1'");
            assertThat(collection(t.c(), "B1").collectedMinor(NOT_PAID)).isEqualTo(3000);
        });
        takeaway(t -> {
            t.unpaid().cancel("E", "A", "BOSS", "B1", 0, "客人没来", "c1");
            var lost = collection(t.c(), "B1");
            assertThat(statuses(lost)).containsExactly(Status.WRITTEN_OFF);
            assertThat(lost.concluded(NOT_PAID)).isTrue();
            assertThat(lost.collectedMinor(NOT_PAID)).isZero();
        });
    }

    /** 先付的、别的店的不归这里管；超过上限、重复的拒绝 */
    @Test void onlyPostpayTableBatchesOfTheStoreAreAnswered() {
        run(c -> {
            c.f().sql().update("UPDATE fnb_order_batch SET pay_mode='PREPAY' WHERE batch_no='B1'");
            var port = collections(c);
            assertThat(port.collections("E", "A", List.of("B1", "NONE"))).isEmpty();
            assertThat(port.collections("E", "OTHER", List.of("B2"))).isEmpty();
            assertThat(code(() -> port.collections("E", "A", List.of("B2", "B2")))).isEqualTo(ErrorCode.BAD_REQUEST);
        });
    }

    /** B1 改成店员后付外带：没有预点单，零售订单 O1，两道菜 3000 */
    private record Takeaway(Context c, PickupReceipts receipts, UnpaidPickupServiceImpl unpaid) {
        DiningPostpayCheckout service() { return c.service(); }

        FnbOrderBatch batch() { return receipts.takeaway("E", "A", "B1"); }

        /** 门店订单收清 */
        void pay(String storeOrder) {
            c.orderStatus().put(storeOrder, "PAID");
        }
    }

    private void takeaway(Consumer<Takeaway> test) {
        run(c -> {
            var sql = c.sql();
            for (var type : List.of(ReturnMapper.class, ReturnItemMapper.class, OrderComponentMapper.class,
                    OperationReceiptMapper.class))
                if (!sql.getConfiguration().hasMapper(type)) sql.getConfiguration().addMapper(type);
            for (var type : List.of(FnbReturn.class, FnbReturnItem.class, FnbOrderComponent.class,
                    FnbOperationReceipt.class)) create(c.f(), type);
            c.f().sql().execute("CREATE UNIQUE INDEX ux_receipt ON fnb_operation_receipt(entity_no,store_no,"
                    + "object_type,object_no,action,request_no)");
            c.f().sql().update("UPDATE fnb_order_batch SET check_no=NULL,fulfillment='PICKUP',cart_no='CART',"
                    + "cart_version=1,accepted_at=NOW(),frozen_request='{\"partyName\":\"王小姐\"}' WHERE batch_no='B1'");
            var receipts = new PickupReceipts(sql.getMapper(OrderBatchMapper.class),
                    sql.getMapper(OperationReceiptMapper.class), new ObjectMapper(), Clock.systemUTC(),
                    new org.springframework.jdbc.support.JdbcTransactionManager(c.f().sql().getDataSource()));
            c.service().withReturns(sql.getMapper(OrderComponentMapper.class), sql.getMapper(ReturnMapper.class),
                    sql.getMapper(ReturnItemMapper.class)).withPickups(receipts);
            test.accept(new Takeaway(c, receipts, new UnpaidPickupServiceImpl(sql.getMapper(OrderBatchMapper.class),
                    receipts, c.service())));
        });
    }

    /** 零售不收这种单：结帐单当场取消，外带还能再收、能作废；以前留下的由轮询取消 */
    @Test void aTakeawayRetailRefusesIsNotLeftCollecting() {
        takeaway(t -> {
            var refused = BizException.of(ErrorCode.BAD_REQUEST);
            t.c().failCreate().set(true);
            assertThat(code(() -> t.service().checkoutBatch("E", "A", "STAFF", "B1", 0, "k1", null, null)))
                    .isEqualTo(ErrorCode.PRICING_OWNER_UNSUPPORTED);
            var stuck = t.c().settlements().selectOne(
                    Wrappers.<FnbSettlement>lambdaQuery().eq(FnbSettlement::getQuoteRef, "BATCH:B1"));
            assertThat(stuck.getStatus()).as("结果不明的留着").isEqualTo("FROZEN");
            doThrow(refused).when(t.c().storeOrders()).create(any());
            assertThat(t.service().recover(stuck).status()).isEqualTo("CANCELLED");

            assertThat(code(() -> t.service().checkoutBatch("E", "A", "STAFF", "B1", 0, "k2", null, null)))
                    .isEqualTo(ErrorCode.BAD_REQUEST);
            assertThat(t.c().f().sql().queryForList("SELECT DISTINCT status FROM fnb_settlement", String.class))
                    .containsExactly("CANCELLED");
        });
    }

    /** 整桌结帐被零售拒绝也一样：桌台退回用餐中 */
    @Test void aTableRetailRefusesGoesBackToOpen() {
        run(c -> {
            doThrow(BizException.of(ErrorCode.BAD_REQUEST)).when(c.storeOrders()).create(any());
            assertThat(code(() -> c.service().checkout("E", "A", "STAFF", "C1", "k1", null, null)))
                    .isEqualTo(ErrorCode.BAD_REQUEST);
            assertThat(c.settlements().activeCheckoutCount("E", "C1")).isZero();
            assertThat(checkStatus(c)).isEqualTo("OPEN");
        });
    }

    @Test void aPostpayTakeawayIsCheckedOutByItsBatchOnlyOnce() {
        takeaway(t -> {
            assertThat(code(() -> t.service().checkoutBatch("E", "A", "STAFF", "B1", 9, "k0", null, null)))
                    .as("页面过期").isEqualTo(ErrorCode.CONFLICT);
            assertThat(code(() -> t.service().checkoutBatch("E", "A", "STAFF", "B2", 0, "k0", null, null)))
                    .as("堂食批次不能按批次结").isEqualTo(ErrorCode.CONFLICT);
            assertThat(code(() -> t.service().checkoutBatch("E", "OTHER", "STAFF", "B1", 0, "k0", null, null)))
                    .isEqualTo(ErrorCode.NOT_FOUND);

            var view = t.service().checkoutBatch("E", "A", "STAFF", "B1", 0, "k1", null, null);

            assertThat(view.status()).isEqualTo("COLLECTING");
            assertThat(view.batchNo()).isEqualTo("B1");
            assertThat(view.checkNo()).isNull();
            assertThat(view.dueMinor()).isEqualTo(3000);
            var command = ArgumentCaptor.forClass(IndustryStoreOrderPort.CreateCommand.class);
            verify(t.c().storeOrders()).create(command.capture());
            assertThat(command.getValue().fulfillment()).isEqualTo("STORE_PICKUP");
            assertThat(command.getValue().lines()).extracting(l -> l.sourceBatchNo() + ":" + l.skuNo() + ":" + l.amountMinor())
                    .containsExactly("B1:SKU1:2000", "B1:SKU2:1000");
            var db = t.c().f().sql();
            assertThat(db.queryForMap("SELECT quote_ref,scope_key,check_no FROM fnb_settlement s JOIN "
                    + "fnb_settlement_item i ON i.settlement_no=s.settlement_no"))
                    .containsEntry("QUOTE_REF", "BATCH:B1").containsEntry("SCOPE_KEY", "BATCH:B1")
                    .containsEntry("CHECK_NO", null);

            assertThat(t.service().checkoutBatch("E", "A", "STAFF", "B1", 0, "k1", null, null).settlementNo())
                    .isEqualTo(view.settlementNo());
            assertThat(t.service().checkoutBatch("E", "A", "STAFF", "B1", 0, "k2", null, null).settlementNo())
                    .as("换一台机器接着收同一张").isEqualTo(view.settlementNo());
            t.pay(view.storeOrderNo());
            assertThat(t.service().recover(row(t.c(), view.settlementNo())).status()).isEqualTo("SETTLED");
            assertThat(code(() -> t.service().checkoutBatch("E", "A", "STAFF", "B1", 0, "k3", null, null)))
                    .as("收清了不能再收一次").isEqualTo(ErrorCode.CONFLICT);
            verify(t.c().storeOrders(), times(1)).create(any());
            assertThat(checkStatus(t.c())).as("不动桌上的帐单").isEqualTo("OPEN");
        });
    }

    @Test void twoTillsCheckingOutTheSameTakeawayMakeOneBill() throws Exception {
        takeaway(t -> {
            try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
                var both = List.of("k1", "k2").stream().map(key -> pool.submit(() -> {
                    try {
                        return t.service().checkoutBatch("E", "A", "STAFF", "B1", 0, key, null, null).settlementNo();
                    } catch (RuntimeException busy) {
                        return null;
                    }
                })).toList();
                for (var one : both) one.get();
            } catch (Exception e) {
                throw new AssertionError(e);
            }
            assertThat(t.c().f().sql().queryForObject("SELECT COUNT(*) FROM fnb_settlement", Integer.class)).isEqualTo(1);
        });
    }

    @Test void anUndecidedReturnBlocksTakeawayCheckoutAndWriteOff() {
        takeaway(t -> {
            t.c().f().sql().update("INSERT INTO fnb_return(entity_no,return_no,store_no,batch_no,status) "
                    + "VALUES('E','R1','A','B1','BUSINESS_REQUESTED')");
            assertThat(code(() -> t.service().checkoutBatch("E", "A", "STAFF", "B1", 0, "k1", null, null)))
                    .isEqualTo(ErrorCode.FOOD_RETURN_PENDING);
            assertThat(code(() -> t.unpaid().cancel("E", "A", "BOSS", "B1", 0, "客人没来", "c1")))
                    .isEqualTo(ErrorCode.FOOD_RETURN_PENDING);
        });
    }

    @Test void unpaidTakeawaysStayListedUntilCollected() {
        takeaway(t -> {
            assertThat(t.unpaid().list("E", "A", "STAFF", 1, 20).records()).singleElement().satisfies(row -> {
                assertThat(row.batchNo()).isEqualTo("B1");
                assertThat(row.partyName()).isEqualTo("王小姐");
                assertThat(row.orderNo()).isEqualTo("O1");
                assertThat(row.subOrderNo()).isEqualTo("S1");
                assertThat(row.dueMinor()).isEqualTo(3000);
                assertThat(row.settlementNo()).isNull();
                assertThat(row.release()).isNull();
            });
            assertThat(t.unpaid().list("E", "OTHER", "STAFF", 1, 20).records()).isEmpty();
            var view = t.service().checkoutBatch("E", "A", "STAFF", "B1", 0, "k1", null, null);
            assertThat(t.unpaid().list("E", "A", "STAFF", 1, 20).records()).singleElement()
                    .satisfies(row -> assertThat(row.settlementNo()).isEqualTo(view.settlementNo()));
            assertThat(code(() -> t.unpaid().cancel("E", "A", "BOSS", "B1", 0, "客人没来", "c1")))
                    .as("正在收款不能作废").isEqualTo(ErrorCode.CONFLICT);

            doThrow(new IllegalStateException("零售读不到")).when(t.c().roots()).getForStore(any(), anyString(), anyString());
            assertThat(t.unpaid().list("E", "A", "STAFF", 1, 20).records()).singleElement()
                    .satisfies(row -> assertThat(row.dueMinor()).as("读不到不能当成没有欠款").isNull());

            t.pay(view.storeOrderNo());
            t.service().recover(row(t.c(), view.settlementNo()));
            t.service().recover(row(t.c(), view.settlementNo()));
            assertThat(t.unpaid().list("E", "A", "STAFF", 1, 20).total()).isZero();
            assertThat(t.c().f().sql().queryForObject("SELECT COUNT(*) FROM fnb_operation_receipt WHERE action='COLLECTED'",
                    Integer.class)).isEqualTo(1);
        });
    }

    /** 台币收不了角分：待收清单显示的，要和结帐时收的一样 */
    @Test void whatIsOwedIsRoundedTheSameWayAsTheBill() {
        takeaway(t -> {
            t.service().withCashStep(currency -> 700);
            assertThat(t.unpaid().list("E", "A", "STAFF", 1, 20).records().getFirst().dueMinor()).isEqualTo(2800);
            assertThat(t.service().checkoutBatch("E", "A", "STAFF", "B1", 0, "k1", null, null).dueMinor()).isEqualTo(2800);
        });
    }

    @Test void writingOffRecordsWhoWhenWhyAndHowMuch() {
        takeaway(t -> {
            assertThat(code(() -> t.unpaid().cancel("E", "A", "BOSS", "B1", 0, " ", "c1")))
                    .isEqualTo(ErrorCode.BAD_REQUEST);
            var done = t.unpaid().cancel("E", "A", "BOSS", "B1", 0, "客人没来", "c1");
            assertThat(done.unpaidMinor()).isEqualTo(3000);
            assertThat(done.currency()).isEqualTo("CNY");
            assertThat(t.unpaid().cancel("E", "A", "BOSS", "B1", 0, "客人没来", "c1").operationNo())
                    .isEqualTo(done.operationNo());
            assertThat(code(() -> t.unpaid().cancel("E", "A", "BOSS", "B1", 0, "换个原因", "c1")))
                    .isEqualTo(ErrorCode.CONFLICT);
            assertThat(code(() -> t.unpaid().cancel("E", "A", "BOSS", "B1", 0, "客人没来", "c2")))
                    .isEqualTo(ErrorCode.CONFLICT);
            assertThat(t.c().f().sql().queryForMap("SELECT operator_no,reason,created_at FROM fnb_operation_receipt"))
                    .containsEntry("OPERATOR_NO", "BOSS").containsEntry("REASON", "客人没来")
                    .doesNotContainEntry("CREATED_AT", null);
            assertThat(t.unpaid().list("E", "A", "STAFF", 1, 20).total()).isZero();
            assertThat(code(() -> t.service().checkoutBatch("E", "A", "STAFF", "B1", 0, "k1", null, null)))
                    .as("作废了不能再收").isEqualTo(ErrorCode.CONFLICT);
        });
    }

    private static DiningPickupVerificationServiceImpl counter(Takeaway t, IndustryFulfillmentPort owner) {
        var sql = t.c().sql();
        var kitchen = mock(KitchenTaskService.class);
        var tasks = new ArrayList<TaskVO>();
        for (String line : List.of("FL1", "FL2")) {
            tasks.add(new TaskVO("T" + line, "K", "B1", line, null, "ST", "MAKE", 1, BigDecimal.ONE, BigDecimal.ZERO,
                    BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, "SERVED", null, null, 0, "MAKE", null, null, null,
                    null, null));
            when(kitchen.events("E", "A", "T" + line))
                    .thenReturn(List.of(new EventVO("EV", "T" + line, "HANDOVER", BigDecimal.ONE, null, null)));
        }
        when(kitchen.queue("E", "A", null, "B1")).thenReturn(tasks);
        when(owner.verifyPickup(any(), anyString())).thenAnswer(call -> {
            IndustryFulfillmentPort.VerifyPickup command = call.getArgument(0);
            return new IndustryFulfillmentPort.Receipt("F", command.reference(), "VERIFIED", "COMPLETED", false, false,
                    "RESERVATION", "ISSUED_UNPAID", 3, 1);
        });
        return new DiningPickupVerificationServiceImpl(sql.getMapper(OrderBatchMapper.class),
                sql.getMapper(CoreOrderBindingMapper.class), kitchen, () -> owner, sql.getMapper(OrderLineMapper.class),
                sql.getMapper(OrderComponentMapper.class)).withUnpaid(t.unpaid());
    }

    @Test void unpaidFoodIsHandedOverOnlyWithAftersaleRightAndAReason() {
        takeaway(t -> {
            var owner = mock(IndustryFulfillmentPort.class);
            var counter = counter(t, owner);
            var plain = new VerifyPickupReq(0L, "123456");
            var release = new VerifyPickupReq(0L, "123456", null, true, "熟客，晚点付");
            assertThatThrownBy(() -> counter.verify("E", "A", "STAFF", "B1", plain, "p1", true))
                    .isInstanceOfSatisfying(BizDetailedException.class, refused -> {
                        assertThat(refused.errorCode()).isEqualTo(ErrorCode.FOOD_PICKUP_UNPAID);
                        assertThat(refused.details()).isEqualTo(Map.of("dueMinor", 3000L, "currency", "CNY"));
                    });
            assertThat(code(() -> counter.verify("E", "A", "STAFF", "B1", release, "p1", false)))
                    .as("服务员不能放行").isEqualTo(ErrorCode.FORBIDDEN);
            assertThat(code(() -> counter.verify("E", "A", "BOSS", "B1",
                    new VerifyPickupReq(0L, "123456", null, true, " "), "p1", true))).isEqualTo(ErrorCode.BAD_REQUEST);
            verify(owner, never()).verifyPickup(any(), anyString());
            assertThat(t.c().f().sql().queryForObject("SELECT COUNT(*) FROM fnb_operation_receipt", Integer.class)).isZero();

            counter.verify("E", "A", "BOSS", "B1", release, "p1", true);
            counter.verify("E", "A", "BOSS", "B1", release, "p1", true);

            assertThat(t.c().f().sql().queryForObject("SELECT COUNT(*) FROM fnb_operation_receipt", Integer.class))
                    .as("重送不多记一次").isEqualTo(1);
            assertThat(t.unpaid().list("E", "A", "STAFF", 1, 20).records()).singleElement().satisfies(row -> {
                assertThat(row.dueMinor()).as("放行后仍算没收").isEqualTo(3000);
                assertThat(row.release().operatorNo()).isEqualTo("BOSS");
                assertThat(row.release().reason()).isEqualTo("熟客，晚点付");
                assertThat(row.release().unpaidMinor()).isEqualTo(3000);
                assertThat(row.release().at()).isBetween(Instant.now().minusSeconds(60), Instant.now().plusSeconds(1));
            });
        });
    }

    /** 读完应收、还没落库的那一刻，另一台机器做完了 {@code other} */
    private static void meanwhile(Takeaway t, Runnable other) {
        var done = new AtomicBoolean();
        var roots = t.c().roots();
        var actual = roots.getForStore(null, "", "O1");
        when(roots.getForStore(any(), anyString(), eq("O1"))).thenAnswer(call -> {
            if (done.compareAndSet(false, true)) other.run();
            return actual;
        });
    }

    private static long live(Takeaway t, String action) {
        return t.c().f().sql().queryForObject("SELECT COUNT(*) FROM fnb_operation_receipt WHERE deleted=0 AND action=?",
                Long.class, action);
    }

    private static final PickupReceipts.Request LATER = new PickupReceipts.Request("BOSS", "熟客，晚点付", "p1");

    @Test void collectingAndReleasingAtTheSameTimeOnlyOneWins() {
        takeaway(t -> {
            meanwhile(t, () -> t.service().checkoutBatch("E", "A", "STAFF", "B1", 0, "k1", null, null));
            assertThat(code(() -> t.service().release(t.batch(), LATER))).isEqualTo(ErrorCode.CONFLICT);
            assertThat(live(t, "RELEASE_UNPAID")).isZero();
            assertThat(t.c().f().sql().queryForObject("SELECT COUNT(*) FROM fnb_settlement", Integer.class)).isEqualTo(1);
        });
        takeaway(t -> {
            meanwhile(t, () -> t.service().release(t.batch(), LATER));
            assertThat(code(() -> t.service().checkoutBatch("E", "A", "STAFF", "B1", 0, "k1", null, null)))
                    .isEqualTo(ErrorCode.CONFLICT);
            assertThat(live(t, "RELEASE_UNPAID")).isOne();
            assertThat(t.c().f().sql().queryForObject("SELECT COUNT(*) FROM fnb_settlement", Integer.class)).isZero();
            assertThat(t.service().checkoutBatch("E", "A", "STAFF", "B1", 0, "k2", null, null).dueMinor())
                    .as("放行之后照样能收").isEqualTo(3000);
        });
    }

    @Test void writingOffAndReleasingAtTheSameTimeOnlyOneWins() {
        takeaway(t -> {
            meanwhile(t, () -> t.unpaid().cancel("E", "A", "BOSS", "B1", 0, "客人没来", "c1"));
            assertThat(code(() -> t.service().release(t.batch(), LATER))).isEqualTo(ErrorCode.CONFLICT);
            assertThat(live(t, "RELEASE_UNPAID")).isZero();
            assertThat(live(t, "CANCEL_UNPAID")).isOne();
        });
        takeaway(t -> {
            meanwhile(t, () -> t.service().release(t.batch(), LATER));
            assertThat(code(() -> t.unpaid().cancel("E", "A", "BOSS", "B1", 0, "客人没来", "c1")))
                    .isEqualTo(ErrorCode.CONFLICT);
            assertThat(live(t, "RELEASE_UNPAID")).isOne();
            assertThat(live(t, "CANCEL_UNPAID")).isZero();
        });
    }

    /** 取餐码不对，餐没交出去：放行记录要撤掉，改对了同一个请求还能再来 */
    @Test void aRefusedHandoverLeavesNoReleaseBehind() {
        takeaway(t -> {
            var owner = mock(IndustryFulfillmentPort.class);
            var counter = counter(t, owner);
            var release = new VerifyPickupReq(0L, "123456", null, true, "熟客，晚点付");
            doThrow(BizException.of(ErrorCode.BAD_REQUEST)).when(owner).verifyPickup(any(), anyString());
            when(owner.query(any(), anyString(), anyString())).thenReturn(new IndustryFulfillmentPort.Receipt(null, null,
                    "NOT_STARTED", "WAIT_FULFILL", true, true, null, null, 3, 1));
            for (int i = 0; i < 2; i++) {
                assertThat(code(() -> counter.verify("E", "A", "BOSS", "B1", release, "p1", true)))
                        .isEqualTo(ErrorCode.BAD_REQUEST);
                assertThat(live(t, "RELEASE_UNPAID")).isZero();
            }
            assertThat(t.unpaid().list("E", "A", "STAFF", 1, 20).records().getFirst().release()).isNull();
            // 问不到交了没有：宁可留着记录
            when(owner.query(any(), anyString(), anyString())).thenThrow(new IllegalStateException("down"));
            assertThat(code(() -> counter.verify("E", "A", "BOSS", "B1", release, "p1", true)))
                    .isEqualTo(ErrorCode.BAD_REQUEST);
            assertThat(live(t, "RELEASE_UNPAID")).isOne();
        });
    }

    /** 日结用的批量判断：没收的不论放行没有都算，作废、收清后不算；堂食不在里面 */
    @Test void oneJudgementTellsTheDayCloseWhichTakeawaysAreUnpaid() {
        takeaway(t -> {
            var rows = t.c().sql().getMapper(OrderBatchMapper.class).selectList(null);
            var orders = Map.of("B1", t.c().roots().getForStore(null, "", "O1"));
            java.util.function.Supplier<DiningPostpayCheckout.PickupDue> now =
                    () -> t.service().pickupDues("E", "A", rows, orders).get("B1");
            assertThat(t.service().pickupDues("E", "A", rows, orders)).containsOnlyKeys("B1");
            assertThat(code(() -> t.service().pickupDues("E", "A", rows, Map.of()))).isEqualTo(ErrorCode.CONFLICT);
            assertThat(now.get().unpaid()).isTrue();
            t.service().release(t.batch(), LATER);
            assertThat(now.get().unpaid()).as("放行后仍没收").isTrue();
            var view = t.service().checkoutBatch("E", "A", "STAFF", "B1", 0, "k1", null, null);
            assertThat(now.get().unpaid()).as("正在收也还没收到").isTrue();
            t.pay(view.storeOrderNo());
            t.service().recover(row(t.c(), view.settlementNo()));
            assertThat(now.get().unpaid()).isFalse();
            assertThat(now.get().collected()).isTrue();
            assertThat(now.get().storeOrderNo()).as("钱收在这张单上").isEqualTo(view.storeOrderNo());
        });
        takeaway(t -> {
            var orders = Map.of("B1", t.c().roots().getForStore(null, "", "O1"));
            t.unpaid().cancel("E", "A", "BOSS", "B1", 0, "客人没来", "c1");
            assertThat(t.service().pickupDues("E", "A", List.of(t.batch()), orders).get("B1").unpaid()).isFalse();
        });
    }

    @Test void aJustPaidTakeawayIsHandedOverWithoutWaitingForThePaymentNotice() {
        takeaway(t -> {
            var owner = mock(IndustryFulfillmentPort.class);
            var counter = counter(t, owner);
            var view = t.service().checkoutBatch("E", "A", "STAFF", "B1", 0, "k1", null, null);
            var plain = new VerifyPickupReq(0L, "123456");
            assertThat(code(() -> counter.verify("E", "A", "STAFF", "B1", plain, "p1")))
                    .isEqualTo(ErrorCode.FOOD_PICKUP_UNPAID);
            t.pay(view.storeOrderNo());
            assertThat(counter.verify("E", "A", "STAFF", "B1", plain, "p1").batchNo()).isEqualTo("B1");
            assertThat(row(t.c(), view.settlementNo()).getStatus()).isEqualTo("SETTLED");
        });
    }

    // ------------------------------------------------------------------ 赠菜（TDD-餐饮赠菜合并与按份拆 §5）

    /** 赠菜服务接真的表；C1 是 FL1 两份 2000、FL2 1000、FL3 1800（批次少收 300），共收 4500 */
    private record Gifting(Context c, CheckGiftServiceImpl gifts, LinePortions portions, ManagerGrantPort grants,
            List<String> trail, CheckCollaborationServiceImpl moves, CheckRegroupServiceImpl regroup,
            CheckRegroupServiceImpl.Parties parties) {
        GiftResultVO give(String key, String line, String qty) {
            return gifts.gift("E", "A", "STAFF", new GiftReq("C1", version(), List.of(new CheckGiftContracts.Item(line,
                    null, qty == null ? null : new BigDecimal(qty))), "等太久", null), null, key);
        }

        long version() {
            return c.f().sql().queryForObject("SELECT version FROM fnb_check WHERE check_no='C1'", Long.class);
        }

        long due() {
            return due("C1");
        }

        long due(String check) {
            return c.service().quote("E", "A", "STAFF", check, null).dueMinor();
        }

        CheckVersion at(String check) {
            return new CheckVersion(check, c.f().sql().queryForObject("SELECT version FROM fnb_check WHERE check_no=?",
                    Long.class, check));
        }

        /** 两桌：C1 留 FL1 两份（赠掉一份），C2 有 B2 整批与从 B1 拆来的 FL2；各收 1000、2500 */
        void twoTables() {
            secondCheck(c);
            // B3 已单独付清：收过钱的桌不能并，另有用例
            c.f().sql().update("UPDATE fnb_order_batch SET check_no='C8' WHERE batch_no='B3'");
            c.f().sql().update("UPDATE fnb_check SET service_state='OPEN',party_size=2");
            c.f().sql().update("UPDATE fnb_check SET party_size=3 WHERE check_no='C2'");
            give("g1", "FL1", "1");
            moves.moveBatches("E", "A", "STAFF", new MoveReq(at("C1"), at("C2"), List.of("B2"), "换座"), "m1");
            moves.moveLines("E", "A", "STAFF", new LineMoveReq(at("C1"), at("C2"), List.of("FL2"), "换座"), "m2");
            assertThat(due("C1")).isEqualTo(1000);
            assertThat(due("C2")).isEqualTo(2500);
        }

        int count(String where) {
            return c.f().sql().queryForObject("SELECT COUNT(*) FROM " + where, Integer.class);
        }
    }

    private void gifting(Consumer<Gifting> test) {
        run(c -> {
            var db = c.f().sql();
            db.execute("CREATE ALIAS IF NOT EXISTS UTC_TIMESTAMP FOR"
                    + " 'ai.neargo.shop.food.scenario.OrderOperationsAcceptanceTest.utc'");
            ReceiptTable.create(db);
            c.sql().getConfiguration().addMapper(OperationReceiptMapper.class);
            c.sql().getConfiguration().addMapper(OrderLinePortionMapper.class);
            c.sql().getConfiguration().addMapper(LineGiftMapper.class);
            create(c.f(), FnbLineGift.class);
            db.execute("CREATE TABLE fnb_business_share_plan(entity_no VARCHAR(32),store_no VARCHAR(32),"
                    + "active_check_no VARCHAR(32),status VARCHAR(32),cancellation_reason VARCHAR(255),"
                    + "updated_by VARCHAR(32),updated_at DATETIME(3),version BIGINT)");
            db.execute("CREATE TABLE fnb_check_freeze(entity_no VARCHAR(32),store_no VARCHAR(32),active_check_no VARCHAR(32))");
            db.execute("CREATE TABLE fnb_service_form(entity_no VARCHAR(32),store_no VARCHAR(32),form_no VARCHAR(32),"
                    + "check_no VARCHAR(32),active_check_no VARCHAR(32),status VARCHAR(16))");
            db.execute("CREATE TABLE IF NOT EXISTS fnb_table_occupancy(entity_no VARCHAR(32),check_no VARCHAR(32),"
                    + "ended_at DATETIME(3),resource_claim_no VARCHAR(32))");
            db.execute("DROP TABLE fnb_check_batch_membership");
            db.execute("DROP TABLE fnb_check_line_membership");
            IndustrySchema.create(c.f().source(), "fnb_check_batch_membership", "fnb_check_line_membership");
            db.execute("CREATE TABLE fnb_check_cart(entity_no VARCHAR(32),store_no VARCHAR(32),check_no VARCHAR(32),"
                    + "status VARCHAR(16),version BIGINT,updated_by VARCHAR(32),updated_at DATETIME(3))");
            db.update("UPDATE fnb_check SET service_state='OPEN'");
            db.update("UPDATE fnb_order_line SET unit='PIECE'");
            db.update("UPDATE fnb_order_line SET qty=2 WHERE food_line_no='FL1'");
            returnTables(c);
            var grants = discounts(c);
            var portions = new LinePortions(c.sql().getMapper(OrderLinePortionMapper.class),
                    c.sql().getMapper(LineGiftMapper.class), c.sql().getMapper(ReturnMapper.class), new ObjectMapper());
            c.service().withPortions(portions);
            var mapper = new FoodBusinessOperationsMapper(c.f().source());
            var trail = new ArrayList<String>();
            var manager = c.f().tx().getTransactionManager();
            var moves = new CheckCollaborationServiceImpl(mapper, new FoodIndustryOperationsMapper(c.f().source()),
                    new CheckBusinessGuardServiceImpl(mapper), mock(RequestIdempotencyPort.class), new ObjectMapper(), manager);
            moves.setPortions(portions);
            var state = new CheckSettlementState(c.checks()).withEvents((event, options) -> {
                if (event instanceof CheckChanged changed) trail.add(changed.action());
                return null;
            }, manager);
            var sessions = mock(DiningSessionService.class);
            var carts = mock(CheckCartService.class);
            var tables = mock(TableOccupancyOperations.class);
            var parties = new CheckRegroupServiceImpl.Parties(() -> sessions, () -> carts, () -> tables);
            var regroup = new CheckRegroupServiceImpl(c.service(), portions, c.checks(),
                    c.sql().getMapper(OrderLineMapper.class), c.sql().getMapper(OperationReceiptMapper.class), mapper,
                    new FoodIndustryOperationsMapper(c.f().source()), new CheckBusinessGuardServiceImpl(mapper), state,
                    parties, new ObjectMapper(), Clock.systemUTC(), manager);
            test.accept(new Gifting(c, new CheckGiftServiceImpl(c.service(), portions,
                    c.sql().getMapper(LineGiftMapper.class), c.sql().getMapper(TableOccupancyMapper.class),
                    c.sql().getMapper(OperationReceiptMapper.class), mapper,
                    new CheckBusinessGuardServiceImpl(mapper), state, () -> grants, () -> null,
                    new GiftCosts(c.sql().getMapper(OrderLineMapper.class), null, null, () -> null),
                    new ObjectMapper(), Clock.systemUTC(), manager), portions, grants, trail, moves,
                    regroup, parties));
        });
    }

    /** 两份里赠一份：应收、帐单、结帐、门店订单都少这一份；谁赠的记在操作记录里 */
    @Test void aGiftedPortionIsServedButNotCharged() {
        gifting(g -> {
            var c = g.c();
            var made = g.give("g1", "FL1", "1");
            assertThat(made.checkVersion()).isEqualTo(1);
            assertThat(made.gifts()).singleElement().satisfies(gift -> {
                assertThat(gift.amountMinor()).isEqualTo(1000);
                assertThat(gift.qty()).isEqualByComparingTo("1");
                assertThat(gift.operatorNo()).isEqualTo("STAFF");
                assertThat(gift.reason()).isEqualTo("等太久");
            });
            assertThat(g.count("fnb_order_line_portion WHERE status='ACTIVE' AND food_line_no='FL1'")).isEqualTo(2);

            var quote = c.service().quote("E", "A", "STAFF", "C1", null);
            assertThat(quote.dueMinor()).isEqualTo(3500);
            assertThat(quote.giftMinor()).isEqualTo(1000);
            var bill = c.service().bill("E", "A", "C1", goods -> Map.of());
            assertThat(bill.payableMinor()).isEqualTo(3500);

            var view = c.service().checkout("E", "A", "STAFF", "C1", "k1");
            assertThat(view.dueMinor()).isEqualTo(3500);
            var command = ArgumentCaptor.forClass(IndustryStoreOrderPort.CreateCommand.class);
            verify(c.storeOrders()).create(command.capture());
            assertThat(command.getValue().lines().stream().mapToLong(IndustryStoreOrderPort.Line::amountMinor).sum()
                    - command.getValue().discountMinor()).isEqualTo(3500);
            assertThat(g.trail()).containsExactly(CheckGiftServiceImpl.GIFT);
            assertThat(c.f().sql().queryForObject("SELECT operator_no FROM fnb_operation_receipt WHERE action=?",
                    String.class, CheckGiftServiceImpl.GIFT)).isEqualTo("STAFF");
            // 正在结帐，不能再改
            assertThat(code(() -> g.give("g2", "FL2", null))).isEqualTo(ErrorCode.CONFLICT);
        });
    }

    /** 重送只赠一次；超过还剩的、已赠完的、旧版本的都拒绝，也不留下半截 */
    @Test void aRepeatedOrOversizedGiftChangesNothing() {
        gifting(g -> {
            var req = new GiftReq("C1", 0L, List.of(new CheckGiftContracts.Item("FL1", null, BigDecimal.ONE)), "熟客", null);
            var first = g.gifts().gift("E", "A", "STAFF", req, null, "same");
            assertThat(g.gifts().gift("E", "A", "STAFF", req, null, "same").operationNo()).isEqualTo(first.operationNo());
            assertThat(g.count("fnb_line_gift")).isEqualTo(1);

            assertThat(code(() -> g.gifts().gift("E", "A", "STAFF", req, null, "stale"))).isEqualTo(ErrorCode.CONFLICT);
            assertThat(code(() -> g.give("k2", "FL1", "2"))).isEqualTo(ErrorCode.FOOD_PORTION_QTY_INVALID);
            assertThat(code(() -> g.give("k3", "FL1", "0.5"))).isEqualTo(ErrorCode.FOOD_PORTION_QTY_INVALID);
            g.give("k4", "FL1", null);
            assertThat(code(() -> g.give("k5", "FL1", null))).isEqualTo(ErrorCode.FOOD_LINE_GIFTED);
            assertThat(g.count("fnb_line_gift")).isEqualTo(2);
            assertThat(g.count("fnb_operation_receipt WHERE object_type='COMMAND'")).isEqualTo(2);
            assertThat(g.version()).isEqualTo(2);
            assertThat(g.due()).isEqualTo(2500);
        });
    }

    /** 没有改价权限的要授权单：无效的拒绝、什么都不改；有效的记下是哪位店长 */
    @Test void aClerkNeedsTheManagersGrantForAGift() {
        gifting(g -> {
            var item = List.of(new CheckGiftContracts.Item("FL2", null, null));
            assertThat(code(() -> g.gifts().gift("E", "A", "CLERK", new GiftReq("C1", 0L, item, "熟客", "BAD"), "N1", "k")))
                    .isEqualTo(ErrorCode.MANAGER_GRANT_INVALID);
            assertThat(g.count("fnb_line_gift")).isZero();

            var req = new GiftReq("C1", 0L, item, "熟客", "G1");
            var made = g.gifts().gift("E", "A", "CLERK", req, "N1", "k1");
            assertThat(made.gifts().getFirst().approverNo()).isEqualTo("BOSS");
            g.gifts().gift("E", "A", "CLERK", req, "N1", "k1");
            verify(g.grants(), times(1)).consume(eq("E"), eq("A"), eq("G1"), eq("biz:order:reprice"), eq("N1"), any());
            // 键相同也不行：不能拿它再撤，也不能换一桌、换一批菜
            assertThat(code(() -> g.gifts().revoke("E", "A", "CLERK", new RevokeReq("C1", 1L,
                    List.of(made.gifts().getFirst().giftNo()), "点错了", "G1"), "N1", "k1")))
                    .isEqualTo(ErrorCode.MANAGER_GRANT_INVALID);
            assertThat(code(() -> g.gifts().gift("E", "A", "CLERK", new GiftReq("C1", 1L,
                    List.of(new CheckGiftContracts.Item("FL3", null, null)), "熟客", "G1"), "N1", "k2")))
                    .as("同一张授权单不能赠第二次").isEqualTo(ErrorCode.MANAGER_GRANT_INVALID);
        });
    }

    /** 店长当场授权的撤销：当场的回应和赠菜纪录都带那位店长 */
    @Test void aRevokedGiftShowsWhoApprovedIt() {
        gifting(g -> {
            var gift = g.give("g1", "FL1", "1").gifts().getFirst().giftNo();
            var undone = g.gifts().revoke("E", "A", "CLERK",
                    new RevokeReq("C1", 1L, List.of(gift), "点错了", "G1"), "N1", "r1");
            assertThat(undone.gifts().getFirst().revokeApproverNo()).isEqualTo("BOSS");
            var listed = g.gifts().list("E", "A", "BOSS", new CheckGiftContracts.ListReq("C1", null, null, null, null));
            assertThat(listed.records()).singleElement()
                    .satisfies(r -> assertThat(r.revokeApproverNo()).isEqualTo("BOSS"));
        });
    }

    /** 核销了授权单但没赠成（桌已经变了）：同一请求重送还认，换一批菜就不认 */
    @Test void aGrantOnlyCoversTheRequestItWasUsedFor() {
        gifting(g -> {
            g.c().f().sql().update("UPDATE fnb_check SET version=1 WHERE check_no='C1'");
            var req = new GiftReq("C1", 0L, List.of(new CheckGiftContracts.Item("FL2", null, null)), "熟客", "G1");
            assertThat(code(() -> g.gifts().gift("E", "A", "CLERK", req, "N1", "k1"))).isEqualTo(ErrorCode.CONFLICT);
            var other = new GiftReq("C1", 0L, List.of(new CheckGiftContracts.Item("FL3", null, null)), "熟客", "G1");
            assertThat(code(() -> g.gifts().gift("E", "A", "CLERK", other, "N1", "k1")))
                    .isEqualTo(ErrorCode.MANAGER_GRANT_INVALID);
            g.c().f().sql().update("UPDATE fnb_check SET version=0 WHERE check_no='C1'");
            assertThat(g.gifts().gift("E", "A", "CLERK", req, "N1", "k1").gifts()).hasSize(1);
        });
    }

    /** 撤销后照原价收；撤过的不能再撤 */
    @Test void aRevokedGiftIsChargedAgain() {
        gifting(g -> {
            var gift = g.give("g1", "FL1", "1").gifts().getFirst().giftNo();
            var undone = g.gifts().revoke("E", "A", "BOSS", new RevokeReq("C1", 1L, List.of(gift), "点错了", null), null, "r1");
            assertThat(undone.gifts().getFirst().status()).isEqualTo("REVOKED");
            assertThat(undone.gifts().getFirst().revokedBy()).isEqualTo("BOSS");
            assertThat(g.due()).isEqualTo(4500);
            assertThat(code(() -> g.gifts().revoke("E", "A", "BOSS", new RevokeReq("C1", 2L, List.of(gift), "点错了", null),
                    null, "r2"))).isEqualTo(ErrorCode.CONFLICT);
            // 撤了可以再赠
            g.give("g2", "FL1", null);
            assertThat(g.due()).isEqualTo(2500);
            assertThat(g.trail()).containsExactly(CheckGiftServiceImpl.GIFT, CheckGiftServiceImpl.REVOKE,
                    CheckGiftServiceImpl.GIFT);
            assertThat(g.gifts().list("E", "A", "STAFF", new CheckGiftContracts.ListReq("C1", null, null, null, null))
                    .total()).isEqualTo(3);
        });
    }

    /** 纪录里的桌是赠的那一刻坐的：之后换桌不改，换桌后再赠的是新桌 */
    @Test void giftRecordsNameTheTablesAtThatMoment() {
        gifting(g -> {
            var db = g.c().f().sql();
            g.give("g1", "FL2", null);
            var moved = LocalDateTime.now(ZoneOffset.UTC);
            db.update("UPDATE fnb_table_occupancy SET ended_at=? WHERE check_no='C1'", moved);
            db.update("INSERT INTO fnb_table_occupancy(entity_no,occupancy_no,table_no,check_no,started_at) "
                    + "VALUES('E','OCC-2','T2','C1',?)", moved);
            g.give("g2", "FL3", null);
            var rows = g.gifts().list("E", "A", "STAFF", new CheckGiftContracts.ListReq("C1", null, null, null, null))
                    .records();
            assertThat(rows).extracting(CheckGiftContracts.GiftVO::foodLineNo, CheckGiftContracts.GiftVO::tableNos)
                    .containsExactly(tuple("FL3", List.of("T2")), tuple("FL2", List.of("T1")));
        });
    }

    /** 折扣只减没赠的菜 */
    @Test void aDiscountIgnoresGiftedDishes() {
        gifting(g -> {
            g.give("g1", "FL1", null);
            var quote = g.c().service().quote("E", "A", "STAFF", "C1", rate(9000));
            assertThat(quote.dueMinor()).isEqualTo(2250);
        });
    }

    /** 整桌都赠：不建门店订单，直接结清关帐；重送认同一张 */
    @Test void aFullyGiftedTableClosesWithoutAStoreOrder() {
        gifting(g -> {
            var c = g.c();
            g.give("g1", "FL1", null);
            g.give("g2", "FL2", null);
            g.give("g3", "FL3", null);
            assertThat(g.due()).isZero();
            var view = c.service().checkout("E", "A", "STAFF", "C1", "k1");
            assertThat(view.status()).isEqualTo("SETTLED");
            assertThat(view.dueMinor()).isZero();
            verify(c.storeOrders(), never()).create(any());
            assertThat(checkStatus(c)).isEqualTo("CLOSED");
            assertThat(c.service().checkout("E", "A", "STAFF", "C1", "k1").settlementNo()).isEqualTo(view.settlementNo());
            assertThat(g.count("fnb_settlement")).isEqualTo(1);
        });
    }

    /** 有份没定案的退菜，那份先不能赠 */
    @Test void aDishBeingReturnedCannotBeGifted() {
        gifting(g -> {
            g.c().f().sql().update("INSERT INTO fnb_return(entity_no,store_no,return_no,batch_no,status) "
                    + "VALUES('E','A','R1','B1','APPROVAL_PENDING')");
            g.c().f().sql().update("INSERT INTO fnb_return_item(entity_no,return_no,food_line_no,qty) VALUES('E','R1','FL1',1)");
            assertThat(code(() -> g.give("g1", "FL1", "1"))).isEqualTo(ErrorCode.FOOD_RETURN_PENDING);
            assertThat(g.count("fnb_line_gift")).isZero();
            assertThat(g.count("fnb_order_line_portion")).isZero();
        });
    }

    // ------------------------------------------------------------------ 合并

    /** 合并后只收一次，等于两桌之和；旧帐单转已并桌，人数相加，桌、会话、购物车都收掉；重送不再并一次 */
    @Test void twoTablesBecomeOneBill() {
        gifting(g -> {
            var c = g.c();
            g.twoTables();
            g.trail().clear();
            var req = new CheckRegroupContracts.MergeReq(g.at("C2"), g.at("C1"), "拼桌");
            var made = g.regroup().merge("E", "A", "STAFF", req, "merge");
            assertThat(made.partySize()).isEqualTo(5);
            assertThat(made.targetVersion()).isEqualTo(g.at("C1").version());
            assertThat(g.due()).isEqualTo(3500);
            assertThat(c.f().sql().queryForMap("SELECT status,service_state,party_size FROM fnb_check WHERE check_no='C2'"))
                    .containsEntry("STATUS", "MERGED").containsEntry("SERVICE_STATE", "RELEASED");
            assertThat(c.f().sql().queryForObject("SELECT party_size FROM fnb_check WHERE check_no='C1'", Integer.class))
                    .isEqualTo(5);
            assertThat(g.trail()).containsExactly(CheckRegroupServiceImpl.MERGE, CheckRegroupServiceImpl.MERGE);
            assertThat(c.f().sql().queryForList("SELECT object_no FROM fnb_operation_receipt WHERE action='CHECK_MERGE'"
                    + " AND operator_no='STAFF' ORDER BY object_no", String.class)).containsExactly("C1", "C2");

            assertThat(g.regroup().merge("E", "A", "STAFF", req, "merge")).isEqualTo(made);
            assertThat(g.due()).isEqualTo(3500);
            assertThat(g.at("C1").version()).isEqualTo(made.targetVersion());
            verify(g.parties().tables().get(), times(2)).mergedAway("E", "A", "C2", "STAFF");
            verify(g.parties().sessions().get(), times(2)).revokeCheckSessions("E", "A", "C2", "STAFF");
            verify(g.parties().carts().get(), times(2)).closeCheckCarts("E", "A", "C2", "STAFF");
            verify(g.parties().tables().get(), never()).mergedAway("E", "A", "C1", "STAFF");

            assertThat(c.service().checkout("E", "A", "STAFF", "C1", "pay").dueMinor()).isEqualTo(3500);
            assertThat(g.count("fnb_settlement")).isEqualTo(1);
            assertThat(code(() -> c.service().checkout("E", "A", "STAFF", "C2", "pay2"))).isNotNull();
        });
    }

    /** 换个方向并也一样：赠送的份、拆过的菜都跟着走 */
    @Test void mergingTheOtherWayGivesTheSameBill() {
        gifting(g -> {
            g.twoTables();
            g.regroup().merge("E", "A", "STAFF", new CheckRegroupContracts.MergeReq(g.at("C1"), g.at("C2"), "拼桌"), "m");
            var quote = g.c().service().quote("E", "A", "STAFF", "C2", null);
            assertThat(quote.dueMinor()).isEqualTo(3500);
            assertThat(quote.giftMinor()).isEqualTo(1000);
        });
    }

    /** 正在结帐、有单没受理完、退菜没定案、版本旧了的都不能并，什么也不改 */
    @Test void tablesInTheMiddleOfSomethingCannotBeMerged() {
        gifting(g -> {
            var c = g.c();
            var db = c.f().sql();
            g.twoTables();
            var before = db.queryForList("SELECT check_no,status,party_size,version FROM fnb_check ORDER BY check_no");
            var req = new CheckRegroupContracts.MergeReq(g.at("C2"), g.at("C1"), "拼桌");

            assertThat(code(() -> g.regroup().merge("E", "A", "STAFF", new CheckRegroupContracts.MergeReq(
                    new CheckVersion("C2", 0), g.at("C1"), "拼桌"), "old"))).isEqualTo(ErrorCode.CONFLICT);

            db.update("INSERT INTO fnb_return(entity_no,store_no,return_no,batch_no,status) "
                    + "VALUES('E','A','R1','B2','APPROVAL_PENDING')");
            db.update("INSERT INTO fnb_return_item(entity_no,return_no,food_line_no,qty) VALUES('E','R1','FL3',1)");
            assertThat(code(() -> g.regroup().merge("E", "A", "STAFF", req, "k1"))).isEqualTo(ErrorCode.FOOD_RETURN_PENDING);
            db.update("DELETE FROM fnb_return");

            db.update("UPDATE fnb_order_batch SET status='PREPARED' WHERE batch_no='B1'");
            assertThat(code(() -> g.regroup().merge("E", "A", "STAFF", req, "k2")))
                    .isEqualTo(ErrorCode.FOOD_CHECK_NOT_MERGEABLE);
            db.update("UPDATE fnb_order_batch SET status='ACCEPTED' WHERE batch_no='B1'");

            db.update("UPDATE fnb_order_batch SET check_no='C2' WHERE batch_no='B3'");
            assertThat(code(() -> g.regroup().merge("E", "A", "STAFF", req, "k2b"))).as("收过钱")
                    .isEqualTo(ErrorCode.FOOD_CHECK_NOT_MERGEABLE);
            db.update("UPDATE fnb_order_batch SET check_no='C8' WHERE batch_no='B3'");

            assertThat(db.queryForList("SELECT check_no,status,party_size,version FROM fnb_check ORDER BY check_no"))
                    .isEqualTo(before);
            c.service().checkout("E", "A", "STAFF", "C1", "pay");
            assertThat(code(() -> g.regroup().merge("E", "A", "STAFF", new CheckRegroupContracts.MergeReq(g.at("C2"),
                    g.at("C1"), "拼桌"), "k3"))).isEqualTo(ErrorCode.FOOD_CHECK_NOT_MERGEABLE);
            assertThat(g.count("fnb_operation_receipt WHERE action='CHECK_MERGE'")).isZero();
            verifyNoInteractions(g.parties().tables().get(), g.parties().sessions().get());
        });
    }

    /** 帐单已经并好、旧桌没收拾完就断了：同一个键重送接着收拾，不会再并一次 */
    @Test void anInterruptedMergeIsFinishedByResending() {
        gifting(g -> {
            g.twoTables();
            var req = new CheckRegroupContracts.MergeReq(g.at("C2"), g.at("C1"), "拼桌");
            doThrow(new IllegalStateException("断了")).doNothing().when(g.parties().tables().get())
                    .mergedAway("E", "A", "C2", "STAFF");
            assertThatThrownBy(() -> g.regroup().merge("E", "A", "STAFF", req, "k")).hasMessage("断了");
            assertThat(g.regroup().merge("E", "A", "STAFF", req, "k").partySize()).isEqualTo(5);
            assertThat(g.due()).isEqualTo(3500);
            verify(g.parties().tables().get(), times(2)).mergedAway("E", "A", "C2", "STAFF");
        });
    }

    // ------------------------------------------------------------------ 按份拆

    private static CheckRegroupContracts.SplitReq split(Gifting g, String line, String portion, String qty) {
        return new CheckRegroupContracts.SplitReq(g.at("C1"), g.at("C2"), List.of(
                new CheckRegroupContracts.SplitItem(line, portion, new BigDecimal(qty))), "各付各的");
    }

    /** 三份 2000 拆一份：分出去的向下取，零头留原桌，两桌合计不变；各结各的，帐目查得到两桌；重送不再拆 */
    @Test void aDishIsSharedByTwoTables() {
        gifting(g -> {
            var c = g.c();
            secondCheck(c);
            c.f().sql().update("UPDATE fnb_order_batch SET check_no='C8' WHERE batch_no='B3'");
            c.f().sql().update("UPDATE fnb_check SET service_state='OPEN'");
            c.f().sql().update("UPDATE fnb_order_line SET qty=3 WHERE food_line_no='FL1'");
            assertThat(g.due()).isEqualTo(4500);
            var req = split(g, "FL1", null, "1");
            var made = g.regroup().split("E", "A", "STAFF", req, "s1");
            assertThat(made.portions()).singleElement().satisfies(p -> {
                assertThat(p.checkNo()).isEqualTo("C2");
                assertThat(p.qty()).isEqualByComparingTo("1");
                assertThat(p.amountMinor()).isEqualTo(666);
            });
            assertThat(g.due("C1")).isEqualTo(3834);
            assertThat(g.due("C2")).isEqualTo(666);
            assertThat(g.at("C1").version()).isEqualTo(made.sourceVersion());
            assertThat(g.at("C2").version()).isEqualTo(made.targetVersion());

            assertThat(g.regroup().split("E", "A", "STAFF", req, "s1")).isEqualTo(made);
            assertThat(g.due("C2")).isEqualTo(666);
            assertThat(g.trail()).containsExactly(CheckRegroupServiceImpl.SPLIT, CheckRegroupServiceImpl.SPLIT);
            assertThat(c.f().sql().queryForList("SELECT object_no FROM fnb_operation_receipt WHERE"
                    + " action='CHECK_LINE_SPLIT' AND operator_no='STAFF' ORDER BY object_no", String.class))
                    .containsExactly("C1", "C2");
            // 拆给别桌的菜不能整道移
            assertThat(code(() -> g.moves().moveLines("E", "A", "STAFF", new LineMoveReq(g.at("C1"), g.at("C2"),
                    List.of("FL1"), "换座"), "m1"))).isEqualTo(ErrorCode.FOOD_LINE_SPLIT);
            assertThat(code(() -> g.moves().currentLineOwner("E", "A", "FL1"))).isEqualTo(ErrorCode.FOOD_LINE_SPLIT);

            assertThat(c.service().checkout("E", "A", "STAFF", "C2", "pay2").dueMinor()).isEqualTo(666);
            assertThat(g.due("C1")).as("另一桌先结，这桌不变").isEqualTo(3834);
            assertThat(c.service().checkout("E", "A", "STAFF", "C1", "pay1").dueMinor()).isEqualTo(3834);
            assertThat(g.count("fnb_settlement")).isEqualTo(2);
            c.f().sql().update("UPDATE fnb_settlement SET status='COLLECTING'");
            assertThat(collections(c).collections("E", "A", List.of("B1")).getFirst().shares()).extracting(Share::checkNo, Share::amountMinor)
                    .containsExactlyInAnyOrder(org.assertj.core.groups.Tuple.tuple("C1", 2334L),
                            org.assertj.core.groups.Tuple.tuple("C2", 666L));
        });
    }

    /** 拆过的再拆、并回来，合计始终不变；整道都拆走的菜可以跟着整道移 */
    @Test void portionsCanBeSplitAgainAndMergedBack() {
        gifting(g -> {
            var c = g.c();
            secondCheck(c);
            c.f().sql().update("UPDATE fnb_order_batch SET check_no='C8' WHERE batch_no='B3'");
            c.f().sql().update("UPDATE fnb_check SET service_state='OPEN',party_size=2");
            c.f().sql().update("UPDATE fnb_order_line SET qty=3 WHERE food_line_no='FL1'");
            g.regroup().split("E", "A", "STAFF", split(g, "FL1", null, "1"), "s1");
            g.regroup().split("E", "A", "STAFF", split(g, "FL1", null, "2"), "s2");
            assertThat(g.due("C1")).isEqualTo(2500);
            assertThat(g.due("C2")).isEqualTo(2000);
            // 都在 C2 了：能从 C2 整道移回来
            g.moves().moveLines("E", "A", "STAFF", new LineMoveReq(g.at("C2"), g.at("C1"), List.of("FL1"), "换座"), "m1");
            assertThat(g.due("C1")).isEqualTo(4500);
            g.regroup().split("E", "A", "STAFF", split(g, "FL1", null, "2"), "s3");
            assertThat(g.due("C1") + g.due("C2")).isEqualTo(4500);
            g.regroup().merge("E", "A", "STAFF", new CheckRegroupContracts.MergeReq(g.at("C2"), g.at("C1"), "拼桌"), "m");
            assertThat(g.due("C1")).isEqualTo(4500);
        });
    }

    /** 两份 2000 的 FL1 各一份在 C1、C2；{@code fee} 是批次级费用，{@code others} 为真时这批还有 C1 的 FL2 1000 */
    private void shared(long fee, boolean others, Consumer<Gifting> test) {
        gifting(g -> {
            var c = g.c();
            var db = c.f().sql();
            secondCheck(c);
            db.update("UPDATE fnb_order_batch SET check_no='C8' WHERE batch_no IN ('B2','B3')");
            db.update("UPDATE fnb_check SET service_state='OPEN'");
            if (!others) db.update("DELETE FROM fnb_order_line WHERE food_line_no='FL2'");
            retail(c, fee, 2, 2000, others);
            g.regroup().split("E", "A", "STAFF", split(g, "FL1", null, "1"), "s1");
            test.accept(g);
        });
    }

    /** 批次原单现在的样子：FL1 还剩几份、多少钱 */
    private static void retail(Context c, long fee, int qty, long amount, boolean others) {
        var ordered = new ArrayList<>(List.of(allocation("L1", 2, 2000)));
        var left = new ArrayList<>(List.of(allocation("L1", qty, amount)));
        if (others) for (var list : List.of(ordered, left)) list.add(allocation("L2", 1, 1000));
        long rest = others ? 1000 : 0;
        doReturn(result("O1", "S1", "WAIT_PAY", 2000 + rest + fee, amount + rest + fee, ordered, left))
                .when(c.roots()).getForStore(any(), anyString(), eq("O1"));
    }

    private static String portionOn(Gifting g, String check) {
        return g.c().f().sql().queryForObject("SELECT portion_no FROM fnb_order_line_portion WHERE status='ACTIVE'"
                + " AND food_line_no='FL1' AND check_no=?", String.class, check);
    }

    /** 核准退掉那桌的一份；{@code paid} 是付款后退的：钱从门店订单退，批次原单不变 */
    private static void approvedReturn(Gifting g, String check, boolean paid) {
        var db = g.c().f().sql();
        String no = "R-" + check;
        db.update("INSERT INTO fnb_return(entity_no,store_no,return_no,batch_no,status,request_snapshot)"
                + " VALUES('E','A',?,'B1','APPROVED',?)", no, "{\"portions\":[{\"foodLineNo\":\"FL1\",\"portionNo\":\""
                + portionOn(g, check) + "\",\"qty\":1}],\"refund\":" + (paid ? "{\"storeOrderNo\":\"SO\"}" : "null") + "}");
        db.update("INSERT INTO fnb_return_item(entity_no,return_no,food_line_no,qty) VALUES('E',?,'FL1',1)", no);
    }

    private static long pay(Gifting g, String check) {
        var view = g.c().service().checkout("E", "A", "STAFF", check, "pay-" + check);
        g.c().f().sql().update("UPDATE fnb_settlement SET status='SETTLED' WHERE settlement_no=?", view.settlementNo());
        g.c().f().sql().update("UPDATE fnb_check SET status='SETTLED' WHERE check_no=?", check);
        return view.dueMinor();
    }

    /** 试算、帐单、待收、合并用的欠款都是这个数 */
    private static void owes(Gifting g, String check, long amount) {
        var service = g.c().service();
        assertThat(g.due(check)).as("试算").isEqualTo(amount);
        assertThat(service.bill("E", "A", check, goods -> Map.of()).payableMinor()).as("帐单").isEqualTo(amount);
        assertThat(service.ownedBatches("E", "A", "STAFF", check).batches().stream()
                .mapToLong(DiningPostpayCheckout.OwnedBatch::dueMinor).sum()).as("待收").isEqualTo(amount);
        assertThat(service.outstanding("E", "A", "STAFF", check).owedMinor()).as("欠款").isEqualTo(amount);
    }

    /** 一桌付清后退掉自己那份：那份的钱从它的门店订单退，不能算到另一桌头上 */
    @Test void aPaidReturnOnOneTableDoesNotChargeTheOther() {
        for (boolean others : List.of(false, true)) shared(0, others, g -> {
            long rest = others ? 1000 : 0;
            assertThat(pay(g, "C1")).isEqualTo(1000 + rest);
            approvedReturn(g, "C1", true);
            owes(g, "C2", 1000);
            assertThat(pay(g, "C2")).isEqualTo(1000);
        });
    }

    /** 付清后退的是赠送的那份：本来就没收钱，另一桌也不多收 */
    @Test void returningAGiftAfterPayingDoesNotChargeTheOther() {
        for (long fee : List.of(0L, 200L)) shared(fee, true, g -> {
            g.give("g1", "FL1", "1");
            // 3000 里 C1 的 FL2 1000、赠掉的 1000、C2 的 1000；费用 200 按累计取整分成 66、67、67
            long first = pay(g, "C1");
            long second = g.due("C2");
            assertThat(first).isEqualTo(fee == 0 ? 1000 : 1067);
            assertThat(second).isEqualTo(fee == 0 ? 1000 : 1067);
            approvedReturn(g, "C1", true);
            owes(g, "C2", second);
            assertThat(pay(g, "C2")).isEqualTo(second);
        });
    }

    /** 真有批次级费用：两桌各担一半，一桌付清再退也不变；没退之前两桌合计等于应收 */
    @Test void aRealBatchFeeIsStillSharedAfterAPaidReturn() {
        shared(200, false, g -> {
            owes(g, "C1", 1100);
            owes(g, "C2", 1100);
            assertThat(pay(g, "C1")).isEqualTo(1100);
            approvedReturn(g, "C1", true);
            owes(g, "C2", 1100);
            assertThat(pay(g, "C2")).isEqualTo(1100);
        });
    }

    /** 先退后结：原单已经减掉那份，退的那桌不用付，另一桌照旧，合计等于退后的应收 */
    @Test void aReturnBeforePayingLowersOnlyItsOwnTable() {
        shared(0, true, g -> {
            approvedReturn(g, "C1", false);
            retail(g.c(), 0, 1, 1000, true);
            owes(g, "C1", 1000);
            owes(g, "C2", 1000);
            assertThat(pay(g, "C1") + pay(g, "C2")).isEqualTo(2000);
        });
    }

    /** 一桌付清、退过自己那份，另一桌再退自己那份：只剩没分完的费用，两桌合计仍等于退后的应收 */
    @Test void theLastTablePaysExactlyWhatIsLeft() {
        shared(200, true, g -> {
            long first = pay(g, "C1");
            assertThat(first).isEqualTo(1000 + 66 + 1000 + 67);
            approvedReturn(g, "C1", true);
            approvedReturn(g, "C2", false);
            retail(g.c(), 200, 1, 1000, true);
            owes(g, "C2", 2200 - first);
        });
        // 没有费用时，零售退菜取整差的一分钱不能向退光的那桌收
        shared(0, false, g -> {
            assertThat(pay(g, "C1")).isEqualTo(1000);
            approvedReturn(g, "C2", false);
            retail(g.c(), 0, 1, 1001, false);
            assertThat(g.c().service().bill("E", "A", "C2", goods -> Map.of()).payableMinor()).isZero();
            assertThat(g.c().service().outstanding("E", "A", "STAFF", "C2").owedMinor()).isZero();
        });
    }

    /** 赠送的份、超过剩余、不是整数、称重的、退菜没定案、版本旧了、在结帐的都拆不了，什么也不改 */
    @Test void portionsThatCannotBeSplitAreLeftAlone() {
        gifting(g -> {
            var c = g.c();
            var db = c.f().sql();
            secondCheck(c);
            db.update("UPDATE fnb_check SET service_state='OPEN'");
            g.give("g1", "FL2", null);
            var portions = g.count("fnb_order_line_portion");
            assertThat(code(() -> g.regroup().split("E", "A", "STAFF", split(g, "FL2", null, "1"), "k1")))
                    .isEqualTo(ErrorCode.FOOD_LINE_GIFTED);
            for (String qty : List.of("3", "0.5"))
                assertThat(code(() -> g.regroup().split("E", "A", "STAFF", split(g, "FL1", null, qty), "k" + qty)))
                        .isEqualTo(ErrorCode.FOOD_PORTION_QTY_INVALID);
            db.update("UPDATE fnb_order_line SET unit='KG' WHERE food_line_no='FL1'");
            assertThat(code(() -> g.regroup().split("E", "A", "STAFF", split(g, "FL1", null, "1"), "k3")))
                    .isEqualTo(ErrorCode.FOOD_PORTION_QTY_INVALID);
            db.update("UPDATE fnb_order_line SET unit='PIECE' WHERE food_line_no='FL1'");
            assertThat(code(() -> g.regroup().split("E", "A", "STAFF", split(g, "NONE", null, "1"), "k4")))
                    .isEqualTo(ErrorCode.CONFLICT);
            var stale = new CheckRegroupContracts.SplitReq(new CheckVersion("C1", 0), g.at("C2"),
                    split(g, "FL1", null, "1").items(), "各付各的");
            assertThat(code(() -> g.regroup().split("E", "A", "STAFF", stale, "k5"))).isEqualTo(ErrorCode.CONFLICT);
            db.update("INSERT INTO fnb_return(entity_no,store_no,return_no,batch_no,status) "
                    + "VALUES('E','A','R1','B1','APPROVAL_PENDING')");
            db.update("INSERT INTO fnb_return_item(entity_no,return_no,food_line_no,qty) VALUES('E','R1','FL1',1)");
            assertThat(code(() -> g.regroup().split("E", "A", "STAFF", split(g, "FL1", null, "1"), "k6")))
                    .isEqualTo(ErrorCode.FOOD_RETURN_PENDING);
            db.update("DELETE FROM fnb_return");
            for (String settling : List.of("C2", "C1")) {
                db.update("UPDATE fnb_check SET status=CASE WHEN check_no=? THEN 'SETTLING' ELSE 'OPEN' END", settling);
                assertThat(code(() -> g.regroup().split("E", "A", "STAFF", split(g, "FL1", null, "1"), "k7" + settling)))
                        .as(settling).isEqualTo(ErrorCode.CONFLICT);
            }
            assertThat(g.count("fnb_order_line_portion")).isEqualTo(portions);
            assertThat(g.count("fnb_operation_receipt WHERE action='CHECK_LINE_SPLIT'")).isZero();
        });
    }

    /** 赠过的菜移到别桌，赠送跟着走：两桌都不收这份，合计不变 */
    @Test void aGiftFollowsItsDishToAnotherTable() {
        gifting(g -> {
            var c = g.c();
            secondCheck(c);
            c.f().sql().update("UPDATE fnb_check SET service_state='OPEN'");
            g.give("g1", "FL1", "1");
            g.moves().moveLines("E", "A", "STAFF", new LineMoveReq(new CheckVersion("C1", 1), new CheckVersion("C2", 0),
                    List.of("FL1"), "换座"), "m1");
            assertThat(g.count("fnb_order_line_portion WHERE status='ACTIVE' AND check_no='C2'")).isEqualTo(2);
            assertThat(g.due()).isEqualTo(2500);
            var there = c.service().quote("E", "A", "STAFF", "C2", null);
            assertThat(there.dueMinor()).isEqualTo(1000);
            assertThat(there.giftMinor()).isEqualTo(1000);
            // 整批移走也一样
            g.moves().moveBatches("E", "A", "STAFF", new MoveReq(new CheckVersion("C1", 2), new CheckVersion("C2", 1),
                    List.of("B2"), "换座"), "m2");
            assertThat(g.due()).isEqualTo(1000);
            assertThat(c.service().quote("E", "A", "STAFF", "C2", null).dueMinor()).isEqualTo(2500);
        });
    }

    // ------------------------------------------------------------------ 整桌附加费（TDD-餐饮附加费开关与两张表）

    /** 零售的算法替身：服务费一成，茶位每人 100，低消 6000，固定收费 FIX 是 500 */
    private static final IndustryTableFeePort RETAIL_FEES = query -> {
        long base = query.lines().stream().mapToLong(IndustryTableFeePort.Line::baseMinor).sum();
        long minimum = query.lines().stream().mapToLong(l -> l.minimumBaseMinor() == null ? l.baseMinor()
                : l.minimumBaseMinor()).sum();
        var fees = query.fees().stream().map(fee -> {
            assertThat(fee.revisionNo()).as("按现行版本算").isNull();
            long amount = "FIX".equals(fee.ruleNo()) ? 500 : switch (fee.kind()) {
                case SERVICE -> base / 10;
                case TEA -> fee.quantity().longValueExact() * 100;
                default -> Math.max(0, 6000 - minimum);
            };
            return new IndustryTableFeePort.FeeResult(fee.ruleNo(), "3", fee.kind(), Method.FIXED, base, amount,
                    TaxClass.STANDARD);
        }).toList();
        return new IndustryTableFeePort.Quote(query.currency(), 0, fees);
    };

    private static void withFees(Context c, IndustryTableFeePort port) {
        IndustrySchema.create(c.f().source(), "fnb_fee_source_binding");
        if (!c.sql().getConfiguration().hasMapper(FeeSourceBindingMapper.class))
            c.sql().getConfiguration().addMapper(FeeSourceBindingMapper.class);
        c.f().sql().update("UPDATE fnb_check SET party_size=3 WHERE party_size IS NULL");
        c.service().withTableFees(new TableFees(c.sql().getMapper(FeeSourceBindingMapper.class), c.checks(),
                () -> port));
    }

    /** {@code check} 空 = 全店 */
    private static void bindFee(Context c, String rule, Kind kind, String check, boolean enabled) {
        c.f().sql().update("INSERT INTO fnb_fee_source_binding(entity_no,store_no,binding_no,binding_scope,check_no,"
                + "rule_no,kind,unit,package_quantity,enabled) VALUES('E','A',?,?,?,?,?,'TABLE',?,?)",
                "B-" + rule + check, check == null ? "*" : check, check, rule, kind.name(),
                kind == Kind.PACKAGING ? 1 : null, enabled);
    }

    /** 一桌两批只收一次，一项一行；试算、顾客帐单、待收、欠款与结帐是同一个数。0 元的不列 */
    @Test void tableFeesAreChargedOnceWithTheSameTotalEverywhere() {
        run(c -> {
            returnTables(c);
            withFees(c, RETAIL_FEES);
            bindFee(c, "SVC", Kind.SERVICE, null, true);
            bindFee(c, "TEA", Kind.TEA, null, true);
            bindFee(c, "MIN", Kind.MINIMUM, null, true);
            bindFee(c, "PACK", Kind.PACKAGING, null, true);
            c.f().sql().update("UPDATE fnb_order_batch SET check_no='C8' WHERE batch_no='B3'");
            // 菜 4800：服务费 480、茶位 300、低消差 1200；优惠 300
            long due = 4500 + 480 + 300 + 1200;
            var quote = c.service().quote("E", "A", "STAFF", "C1", null);
            assertThat(List.of(quote.goodsMinor(), quote.feeMinor(), quote.dueMinor()))
                    .containsExactly(4800L, 1980L, due);
            var bill = bill(c);
            assertThat(List.of(bill.goodsMinor(), bill.feeMinor(), bill.payableMinor()))
                    .containsExactly(4800L, 1980L, due);
            assertThat(bill.feesUnknown()).isNull();
            assertThat(new DiningTenderServiceImpl(c.service()).staffTender("E", "A", "STAFF", "C1").dueMinor())
                    .isEqualTo(due);
            assertThat(c.service().outstanding("E", "A", "STAFF", "C1").owedMinor()).isEqualTo(due);

            assertThat(c.service().checkout("E", "A", "STAFF", "C1", "k1").dueMinor()).isEqualTo(due);
            var command = ArgumentCaptor.forClass(IndustryStoreOrderPort.CreateCommand.class);
            verify(c.storeOrders()).create(command.capture());
            assertThat(command.getValue().lines()).filteredOn(l -> l.skuNo() == null).containsExactly(
                    new IndustryStoreOrderPort.Line(null, null, "food.fee.minimum", 1, 1200, TaxClass.STANDARD),
                    new IndustryStoreOrderPort.Line(null, null, "food.fee.service", 1, 480, TaxClass.STANDARD),
                    new IndustryStoreOrderPort.Line(null, null, "food.fee.tea", 1, 300, TaxClass.STANDARD));
        });
    }

    /** 人工折扣只减菜钱；这桌单独停掉的那一项不收，全店的其他项照收 */
    @Test void aDiscountLeavesFeesWholeAndATableCanOptOut() {
        run(c -> {
            withFees(c, RETAIL_FEES);
            discounts(c);
            bindFee(c, "SVC", Kind.SERVICE, null, true);
            bindFee(c, "TEA", Kind.TEA, null, true);
            bindFee(c, "SVC", Kind.SERVICE, "C1", false);
            assertThat(c.service().quote("E", "A", "STAFF", "C1", rate(8000)).dueMinor()).isEqualTo(3600 + 300);
        });
    }

    /** B1 改成两道菜 {@code first}、{@code second}（分），{@code left} 是退菜后剩的；桌上只有这一批 */
    private static void onlyBatch(Context c, long first, long second, List<IndustryOrderPort.Allocation> left) {
        c.f().sql().update("UPDATE fnb_order_batch SET check_no='C8' WHERE batch_no IN ('B2','B3')");
        var ordered = List.of(allocation("L1", 2, first), allocation("L2", 1, second));
        long now = left.stream().mapToLong(IndustryOrderPort.Allocation::amountMinor).sum();
        doReturn(result("O1", "S1", "WAIT_PAY", first + second, now, ordered, left))
                .when(c.roots()).getForStore(any(), anyString(), eq("O1"));
    }

    private static IndustryStoreOrderPort.CreateCommand sent(Context c) {
        var command = ArgumentCaptor.forClass(IndustryStoreOrderPort.CreateCommand.class);
        verify(c.storeOrders()).create(command.capture());
        return command.getValue();
    }

    private static List<Long> amounts(Context c, DiningCheckoutBenefit chosen) {
        var quote = c.service().quote("E", "A", "STAFF", "C1", chosen);
        return List.of(quote.goodsMinor(), quote.feeMinor(), quote.dueMinor());
    }

    /** Pocket 实测：270 元的菜加一成服务费，服务费单列不摊进菜钱；八折只减菜钱；退一份只退那份菜的钱 */
    @Test void theServiceChargeStaysOutOfTheDishes() {
        run(c -> {
            withFees(c, RETAIL_FEES);
            discounts(c);
            bindFee(c, "SVC", Kind.SERVICE, null, true);
            onlyBatch(c, 21600, 5400, List.of(allocation("L1", 2, 21600), allocation("L2", 1, 5400)));
            assertThat(amounts(c, null)).containsExactly(27000L, 2700L, 29700L);
            assertThat(amounts(c, rate(8000))).containsExactly(27000L, 2700L, 24300L);
            c.service().checkout("E", "A", "STAFF", "C1", "pay");
            assertThat(sent(c).lines()).filteredOn(l -> l.skuNo() != null)
                    .extracting(IndustryStoreOrderPort.Line::amountMinor).containsExactly(21600L, 5400L);
        });
    }

    /** Pocket 实测：退掉一道后，服务费按剩下的菜重算 */
    @Test void returningADishTakesItsServiceChargeToo() {
        run(c -> {
            withFees(c, RETAIL_FEES);
            bindFee(c, "SVC", Kind.SERVICE, null, true);
            onlyBatch(c, 5000, 12000, List.of(allocation("L1", 2, 5000), allocation("L2", 1, 12000)));
            assertThat(amounts(c, null)).containsExactly(17000L, 1700L, 18700L);
            onlyBatch(c, 5000, 12000, List.of(allocation("L1", 0, 0), allocation("L2", 1, 12000)));
            assertThat(amounts(c, null)).containsExactly(12000L, 1200L, 13200L);
        });
    }

    /** 零售还按原来的件数、0 元报的菜，整道退掉了就不进门店订单 */
    @Test void aDishReturnedWholeIsNotOnTheStoreOrder() {
        run(c -> {
            returnTables(c);
            onlyBatch(c, 5000, 12000, List.of(allocation("L1", 2, 0), allocation("L2", 1, 12000)));
            c.f().sql().update("UPDATE fnb_order_line SET qty=2 WHERE food_line_no='FL1'");
            c.f().sql().update("INSERT INTO fnb_return(entity_no,return_no,store_no,batch_no,status) "
                    + "VALUES('E','R1','A','B1','APPROVED')");
            c.f().sql().update("INSERT INTO fnb_return_item(entity_no,return_item_no,return_no,food_line_no,qty) "
                    + "VALUES('E','RI1','R1','FL1',2)");
            c.service().checkout("E", "A", "STAFF", "C1", "pay");
            assertThat(sent(c).lines()).extracting(IndustryStoreOrderPort.Line::amountMinor).containsExactly(12000L);
        });
    }

    /** 赠菜不收服务费，但算进低消；要收钱的菜都赠掉了，就什么都不收 */
    @Test void giftsCountTowardsTheMinimumOnly() {
        gifting(g -> {
            var c = g.c();
            c.f().sql().update("UPDATE fnb_order_batch SET check_no='C8' WHERE batch_no IN ('B2','B3')");
            withFees(c, RETAIL_FEES);
            bindFee(c, "SVC", Kind.SERVICE, null, true);
            bindFee(c, "MIN", Kind.MINIMUM, null, true);
            assertThat(g.due()).isEqualTo(3000 + 300 + 3000);
            g.give("g1", "FL1", "1");
            assertThat(g.due()).as("服务费少 100，低消差不变").isEqualTo(2000 + 200 + 3000);
            g.give("g2", "FL1", null);
            g.give("g3", "FL2", null);
            assertThat(g.due()).isZero();
        });
    }

    /** 并桌后固定费只收一份、按人收的照合并后的人数，被并那桌单独挂的不带过来（用户 2026-12-24） */
    @Test void aMergedTablePaysOneSetOfFees() {
        gifting(g -> {
            var c = g.c();
            g.twoTables();
            withFees(c, RETAIL_FEES);
            bindFee(c, "FIX", Kind.SERVICE, null, true);
            bindFee(c, "TEA", Kind.TEA, null, true);
            bindFee(c, "SVC", Kind.SERVICE, "C2", true);
            assertThat(g.due("C1")).isEqualTo(1000 + 500 + 200);
            assertThat(g.due("C2")).isGreaterThan(2500 + 500 + 300);
            g.regroup().merge("E", "A", "STAFF", new CheckRegroupContracts.MergeReq(g.at("C2"), g.at("C1"), "拼桌"), "k");
            assertThat(g.due("C1")).isEqualTo(3500 + 500 + 500);
        });
    }

    /** 附加费的设置坏了，两桌照样能并；并完还是结不了帐，要先去改设置 */
    @Test void tablesStillMergeWhenFeesCannotBeWorkedOut() {
        gifting(g -> {
            var c = g.c();
            g.twoTables();
            withFees(c, query -> { throw BizException.of(ErrorCode.NOT_FOUND); });
            bindFee(c, "FIX", Kind.SERVICE, null, true);
            g.regroup().merge("E", "A", "STAFF", new CheckRegroupContracts.MergeReq(g.at("C2"), g.at("C1"), "拼桌"), "k");
            var owed = c.service().outstanding("E", "A", "STAFF", "C1");
            assertThat(owed.owedMinor()).isEqualTo(3500);
            assertThat(owed.feesUnknown()).isTrue();
            assertThat(code(() -> g.due("C1"))).isEqualTo(ErrorCode.FOOD_TABLE_FEE_INVALID);
        });
    }

    /** 拆成两桌各付各的：固定费两桌各收一次（用户 2026-12-23） */
    @Test void eachTableOfASplitPaysItsOwnFees() {
        shared(0, true, g -> {
            withFees(g.c(), RETAIL_FEES);
            bindFee(g.c(), "FIX", Kind.SERVICE, null, true);
            assertThat(g.due("C1")).isEqualTo(2000 + 500);
            assertThat(g.due("C2")).isEqualTo(1000 + 500);
        });
    }

    /** 只剩 0 元的菜：没有要收钱的菜就不收附加费，不去问零售，取消开台也不会被当成设置有误挡住 */
    @Test void aTableWithOnlyFreeDishesOwesNoFees() {
        run(c -> {
            returnTables(c);
            withFees(c, query -> { throw new AssertionError("没有要收钱的菜，不该问"); });
            bindFee(c, "TEA", Kind.TEA, null, true);
            onlyBatch(c, 0, 0, List.of(allocation("L1", 2, 0), allocation("L2", 1, 0)));
            var owed = c.service().outstanding("E", "A", "STAFF", "C1");
            assertThat(owed.owedMinor()).isZero();
            assertThat(owed.feesUnknown()).isFalse();
        });
    }

    /** 规则没了就不能结帐，桌还开着；顾客照样看得到帐单，标明没算附加费。零售没接上也不能当成不收 */
    @Test void feesThatCannotBeWorkedOutStopCheckoutButNotTheBill() {
        for (var example : Map.of(ErrorCode.NOT_FOUND, ErrorCode.FOOD_TABLE_FEE_INVALID,
                ErrorCode.CONFLICT, ErrorCode.FOOD_TABLE_FEE_INVALID,
                ErrorCode.PRICING_OWNER_UNSUPPORTED, ErrorCode.PRICING_OWNER_UNSUPPORTED).entrySet()) run(c -> {
            returnTables(c);
            withFees(c, query -> { throw BizException.of(example.getKey()); });
            c.f().sql().update("UPDATE fnb_order_batch SET check_no='C8' WHERE batch_no='B3'");
            bindFee(c, "SVC", Kind.SERVICE, null, true);
            assertThat(code(() -> c.service().checkout("E", "A", "STAFF", "C1", "k1"))).isEqualTo(example.getValue());
            assertThat(checkStatus(c)).isEqualTo("OPEN");
            assertThat(c.settlements().selectCount(null)).isZero();
            var bill = bill(c);
            assertThat(bill.feesUnknown()).isTrue();
            assertThat(bill.payableMinor()).isEqualTo(4500);
            var owed = c.service().outstanding("E", "A", "STAFF", "C1");
            assertThat(owed.owedMinor()).isEqualTo(4500);
            assertThat(owed.feesUnknown()).isTrue();
            assertThat(c.service().outstandings("E", "A", "STAFF", List.of("C1"))).as("列表不显示少算的数").isEmpty();
        });
        // 一时连不上：重来就好，不当成设置有误
        run(c -> {
            returnTables(c);
            withFees(c, query -> { throw new IllegalStateException("down"); });
            c.f().sql().update("UPDATE fnb_order_batch SET check_no='C8' WHERE batch_no='B3'");
            bindFee(c, "SVC", Kind.SERVICE, null, true);
            assertThatThrownBy(() -> c.service().outstanding("E", "A", "STAFF", "C1"))
                    .isInstanceOf(IllegalStateException.class);
        });
        run(c -> {
            withFees(c, null);
            bindFee(c, "SVC", Kind.SERVICE, null, true);
            assertThat(code(() -> c.service().quote("E", "A", "STAFF", "C1", null)))
                    .isEqualTo(ErrorCode.PRICING_OWNER_UNSUPPORTED);
        });
    }
}
