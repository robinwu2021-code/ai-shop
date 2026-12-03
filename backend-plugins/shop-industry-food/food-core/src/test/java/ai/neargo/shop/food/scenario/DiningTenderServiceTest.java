package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.CollectTenderReq;
import ai.neargo.shop.food.mapper.FoodMappers.CoreOrderBindingMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.service.DiningTenderGateway;
import ai.neargo.shop.food.service.DiningTenderService;
import ai.neargo.shop.food.service.impl.DiningTenderServiceImpl;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mybatis.spring.SqlSessionTemplate;

/** Real batch/binding rows; the core reader and the not-yet-landed core settlement owner are fakes. */
class DiningTenderServiceTest extends FoodWriteGuardFixture {
    private record Context(DiningTenderService service, IndustryOrderPort orders, DiningTenderGateway gateway,
            DiningTenderService withoutGateway) { }

    private void run(Consumer<Context> test) {
        runner().run(context -> {
            var f = prepare(context);
            String common = "id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_no VARCHAR(32) DEFAULT 'MAIN',entity_no VARCHAR(32),"
                    + "created_at DATETIME(3),created_by VARCHAR(32),updated_at DATETIME(3),updated_by VARCHAR(32),"
                    + "version BIGINT DEFAULT 0,deleted INT DEFAULT 0,";
            f.sql().execute("CREATE TABLE fnb_order_batch (" + common + "batch_no VARCHAR(32),store_no VARCHAR(32),check_no VARCHAR(32),"
                    + "request_key VARCHAR(64),request_hash VARCHAR(64),source VARCHAR(32),buyer_no VARCHAR(32),party_no VARCHAR(32),operator_no VARCHAR(32),"
                    + "status VARCHAR(24),frozen_request TEXT,accepted_at DATETIME(3),cart_no VARCHAR(32),cart_version BIGINT,quote_ref VARCHAR(32),"
                    + "quote_hash VARCHAR(64),business_date DATE,policy_no VARCHAR(32),fulfillment VARCHAR(32),pay_mode VARCHAR(16),"
                    + "scheduled_at DATETIME(3),actor_realm VARCHAR(32),payer_ref VARCHAR(32),quota_claim_refs TEXT,next_recovery_at DATETIME(3))");
            f.sql().execute("CREATE TABLE fnb_core_order_binding (" + common + "binding_no VARCHAR(32),batch_no VARCHAR(32),payment_root_no VARCHAR(32),"
                    + "store_order_no VARCHAR(32) UNIQUE,status VARCHAR(24))");
            // Check C1 in store A: two accepted postpay batches, one prepay, one cancelled; C2 and store Z are noise.
            batch(f, "B1", "A", "C1", "POSTPAY", "ACCEPTED", "O1", "S1");
            batch(f, "B2", "A", "C1", "POSTPAY", "ACCEPTED", "O2", "S2");
            batch(f, "B3", "A", "C1", "PREPAY", "ACCEPTED", "O3", "S3");
            batch(f, "B4", "A", "C1", "POSTPAY", "CANCELLED", "O4", "S4");
            batch(f, "B5", "A", "C2", "POSTPAY", "ACCEPTED", "O5", "S5");
            batch(f, "B6", "Z", "C1", "POSTPAY", "ACCEPTED", "O6", "S6");
            var sql = context.getBean(SqlSessionTemplate.class);
            for (var type : List.of(OrderBatchMapper.class, CoreOrderBindingMapper.class))
                if (!sql.getConfiguration().hasMapper(type)) sql.getConfiguration().addMapper(type);
            var orders = mock(IndustryOrderPort.class);
            var status = Map.of("O1", "PAID", "O2", "WAIT_PAY", "O5", "WAIT_PAY", "O6", "WAIT_PAY");
            when(orders.getForStore(any(), eq("STAFF"), anyString())).thenAnswer(invocation -> {
                String order = invocation.getArgument(2);
                Scope scope = invocation.getArgument(0);
                assertThat(scope).isEqualTo(new Scope("MAIN", "E", "A"));
                return result(order, "S" + order.substring(1), status.getOrDefault(order, "WAIT_PAY"),
                        "O1".equals(order) ? 2100L : 5800L);
            });
            var gateway = mock(DiningTenderGateway.class);
            when(gateway.collect(any())).thenAnswer(invocation -> {
                DiningTenderGateway.Collect c = invocation.getArgument(0);
                return new DiningTenderGateway.Receipt(c.orderNo(), c.method(), "SUCCESS", c.amountMinor(), c.currency(), "T-" + c.orderNo(), 9L);
            });
            var batches = sql.getMapper(OrderBatchMapper.class);
            var bindings = sql.getMapper(CoreOrderBindingMapper.class);
            test.accept(new Context(new DiningTenderServiceImpl(batches, bindings, () -> orders, () -> gateway), orders, gateway,
                    new DiningTenderServiceImpl(batches, bindings, () -> orders, () -> null)));
        });
    }

    private static void batch(Fixture f, String batch, String store, String check, String mode, String status, String root, String sub) {
        f.sql().update("INSERT INTO fnb_order_batch(entity_no,batch_no,store_no,check_no,status,source,fulfillment,pay_mode) "
                + "VALUES('E',?,?,?,?,'WAITER','DINE_IN',?)", batch, store, check, status, mode);
        f.sql().update("INSERT INTO fnb_core_order_binding(entity_no,binding_no,batch_no,payment_root_no,store_order_no,status) "
                + "VALUES('E',?,?,?,?,'BOUND')", "BIND" + batch, batch, root, sub);
    }

    private static IndustryOrderPort.Result result(String order, String sub, String status, long amount) {
        return new IndustryOrderPort.Result(order, sub, "Q", status, "CNY", amount, 1, 3, List.of(), "POSTPAY",
                "FULFILLING", true, null, null, null);
    }

    private static CollectTenderReq cash(long amount) { return new CollectTenderReq("CASH", amount, "CNY", null, null); }

    private static ErrorCode code(Runnable action) {
        try { action.run(); } catch (BizException e) { return e.errorCode(); }
        throw new AssertionError("expected BizException");
    }

    @Test void tenderListsAcceptedPostpayOrdersAndSumsUnpaid() {
        run(c -> {
            var tender = c.service.staffTender("E", "A", "STAFF", "C1");
            assertThat(tender.orders()).extracting(o -> o.batchNo() + ":" + o.orderNo() + ":" + o.subOrderNo() + ":" + o.status() + ":" + o.dueMinor())
                    .containsExactly("B1:O1:S1:PAID:2100", "B2:O2:S2:WAIT_PAY:5800");
            assertThat(tender.checkNo()).isEqualTo("C1");
            assertThat(tender.currency()).isEqualTo("CNY");
            assertThat(tender.dueMinor()).isEqualTo(5800);
            assertThat(tender.paidMinor()).isEqualTo(2100);
            assertThat(tender.allPaid()).isFalse();
        });
    }

    @Test void collectPassesStaffMethodFullAmountAndDerivedKey() {
        run(c -> {
            var receipt = c.service.staffCollect("E", "A", "STAFF", "C1", "O2",
                    new CollectTenderReq("CARD", 5800, "CNY", null, "POS-778"), "k-o2");
            assertThat(receipt.status()).isEqualTo("SUCCESS");
            assertThat(receipt.method()).isEqualTo("CARD");
            assertThat(receipt.tradeNo()).isEqualTo("T-O2");
            var command = ArgumentCaptor.forClass(DiningTenderGateway.Collect.class);
            verify(c.gateway).collect(command.capture());
            var sent = command.getValue();
            assertThat(List.of(sent.entityNo(), sent.storeNo(), sent.actorNo(), sent.orderNo(), sent.currency(), sent.terminalRef()))
                    .containsExactly("E", "A", "STAFF", "O2", "CNY", "POS-778");
            assertThat(sent.method()).isEqualTo(DiningTenderGateway.Method.CARD);
            assertThat(sent.amountMinor()).isEqualTo(5800);
            assertThat(sent.requestKey()).matches("[0-9a-f]{64}").isNotEqualTo("k-o2");
            c.service.staffCollect("E", "A", "STAFF", "C1", "O2", new CollectTenderReq("CARD", 5800, "CNY", null, "POS-778"), "k-o2");
            var again = ArgumentCaptor.forClass(DiningTenderGateway.Collect.class);
            verify(c.gateway, org.mockito.Mockito.times(2)).collect(again.capture());
            assertThat(again.getAllValues().get(1).requestKey()).isEqualTo(sent.requestKey());
        });
    }

    @Test void partialOrOverOrOtherCurrencyIsConflictWithoutCollect() {
        run(c -> {
            assertThat(code(() -> c.service.staffCollect("E", "A", "STAFF", "C1", "O2", cash(5000), "k"))).isEqualTo(ErrorCode.CONFLICT);
            assertThat(code(() -> c.service.staffCollect("E", "A", "STAFF", "C1", "O2", cash(6000), "k"))).isEqualTo(ErrorCode.CONFLICT);
            assertThat(code(() -> c.service.staffCollect("E", "A", "STAFF", "C1", "O2",
                    new CollectTenderReq("CASH", 5800, "USD", null, null), "k"))).isEqualTo(ErrorCode.CONFLICT);
            verify(c.gateway, never()).collect(any());
        });
    }

    @Test void orderOutsideThisCheckIsNotFound() {
        run(c -> {
            for (String order : List.of("O3", "O4", "O5", "O6", "NOPE"))
                assertThat(code(() -> c.service.staffCollect("E", "A", "STAFF", "C1", order, cash(5800), "k")))
                        .as(order).isEqualTo(ErrorCode.NOT_FOUND);
            verify(c.gateway, never()).collect(any());
        });
    }

    @Test void paidOrderReplaysByKeyWithoutCollectingAgain() {
        run(c -> {
            when(c.gateway.query(eq("E"), eq("A"), eq("STAFF"), eq("O1"), anyString())).thenReturn(
                    new DiningTenderGateway.Receipt("O1", DiningTenderGateway.Method.SCAN, "SUCCESS", 2100, "CNY", "WX1", 7L));
            var receipt = c.service.staffCollect("E", "A", "STAFF", "C1", "O1",
                    new CollectTenderReq("SCAN", 2100, "CNY", "134567", null), "k-o1");
            assertThat(receipt.status()).isEqualTo("SUCCESS");
            assertThat(receipt.tradeNo()).isEqualTo("WX1");
            verify(c.gateway, never()).collect(any());
        });
    }

    @Test void scanNeedsAuthCodeAndCashRejectsIt() {
        run(c -> {
            assertThat(code(() -> c.service.staffCollect("E", "A", "STAFF", "C1", "O2",
                    new CollectTenderReq("SCAN", 5800, "CNY", null, null), "k"))).isEqualTo(ErrorCode.BAD_REQUEST);
            assertThat(code(() -> c.service.staffCollect("E", "A", "STAFF", "C1", "O2",
                    new CollectTenderReq("CASH", 5800, "CNY", "134567", null), "k"))).isEqualTo(ErrorCode.BAD_REQUEST);
            assertThat(code(() -> c.service.staffCollect("E", "A", "STAFF", "C1", "O2",
                    new CollectTenderReq("CASH", 5800, "CNY", null, "POS-1"), "k"))).isEqualTo(ErrorCode.BAD_REQUEST);
            assertThat(code(() -> c.service.staffCollect("E", "A", "STAFF", "C1", "O2",
                    new CollectTenderReq("CHEQUE", 5800, "CNY", null, null), "k"))).isEqualTo(ErrorCode.BAD_REQUEST);
            verify(c.gateway, never()).collect(any());
        });
    }

    @Test void missingCoreGatewayIsUnsupportedButTenderStillReads() {
        run(c -> {
            assertThat(c.withoutGateway.staffTender("E", "A", "STAFF", "C1").orders()).hasSize(2);
            assertThat(code(() -> c.withoutGateway.staffCollect("E", "A", "STAFF", "C1", "O2", cash(5800), "k")))
                    .isEqualTo(ErrorCode.PRICING_OWNER_UNSUPPORTED);
        });
    }
}
