package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;

import ai.neargo.shop.food.service.DiningTransactionRecoveryService;
import ai.neargo.shop.spi.trade.IndustryOrderPort;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

/** 送单没落定、两个人同意留到隔天，之后才成单收到的钱，日结要正好算一次（TDD-餐饮结转查询与再查 §6）。 */
class FoodCarriedMoneyNativeIT extends FoodPayFlowNativeSupport {
    @MockitoSpyBean IndustryOrderPort retail;
    @Autowired DiningTransactionRecoveryService recovery;

    @Override String payPolicy() { return "PREPAY"; }

    /** 零售建成了单、回话丢了 → 留到隔天 → 查清成单 → 收款 → 隔天补收一次 → 退一道，退在退的那天 */
    @Test
    void moneyOfAnOrderFoundTheNextDayIsCountedOnce() throws Exception {
        var before = retailMoney();
        String buyer = buyer().userNo(), table = host.table(staff).path("tableNo").asString();
        doAnswer(call -> {
            call.callRealMethod();
            throw new IllegalStateException("answer lost");
        }).when(retail).placeForService(any(), any(), any(), anyBoolean());
        String cart = staffCart(Map.of());
        var lost = host.request("POST", "/biz/x/food/batch/place", quoted(cart, Map.of("buyerNo", buyer,
                "tableNo", table)), staff, host.key());
        assertThat(lost.path("code").asInt()).as(lost.toString()).isNotZero();
        doCallRealMethod().when(retail).placeForService(any(), any(), any(), anyBoolean());
        String batch = sql.queryForObject("SELECT batch_no FROM " + ind("fnb_order_batch") + " WHERE cart_no=?",
                String.class, cart);
        assertThat(status(batch)).isEqualTo("UNKNOWN");

        var day = LocalDate.now(ZoneOffset.UTC).minusDays(6);
        var next = day.plusDays(1);
        moveToEndedDay(day, List.of(batch), List.of());
        var origin = previewDay(day);
        assertThat(unresolved(origin, "issues")).containsExactly(Map.entry(batch, "ORDER_PENDING"));
        carry(origin, next);
        var first = signed(origin, false);

        sql.update("UPDATE " + ind("fnb_order_batch") + " SET next_recovery_at=NULL WHERE batch_no=?", batch);
        recovery.recoverDue(100);
        assertThat(status(batch)).as("补查找到原来那张单").isEqualTo("BOUND");
        assertThat(unresolved(previewDay(next), "issues")).as("还没付，继续留着").containsValue("CARRIED").hasSize(1);

        var order = sql.queryForMap("SELECT store_order_no,pay_amount FROM ord_store_order WHERE store_order_no="
                + "(SELECT store_order_no FROM " + ind("fnb_core_order_binding") + " WHERE batch_no=?)", batch);
        String storeOrder = order.get("store_order_no").toString();
        long amount = ((Number) order.get("pay_amount")).longValue();
        collect(storeOrder, amount);
        acceptPaid(batch, storeOrder);
        sql.update("UPDATE " + ind("fnb_order_batch") + " SET accepted_at=? WHERE batch_no=?", next.atTime(12, 0), batch);

        var found = previewDay(next);
        assertThat(unresolved(found, "issues")).isEmpty();
        var second = signed(found, false);
        assertThat(second.path("lateCollected")).hasSize(1);
        assertThat(second.path("lateCollected").get(0).path("batchNo").asString()).isEqualTo(batch);
        assertThat(second.path("lateCollected").get(0).path("businessDate").asString()).isEqualTo(day.toString());
        assertThat(second.path("money").path("lateCollectedMinor").asLong()).isEqualTo(amount);
        assertThat(reportOf(next.plusDays(1)).path("lateCollected")).as("之后不再算").isEmpty();
        assertThat(reportOf(day).path("money")).as("原来那天不改").isEqualTo(first.path("money"));

        cookFirstLine(batch);
        refundOneDish(batch, storeOrder, amount);
        long collected = 0, refunded = 0;
        for (var date : List.of(day, next, next.plusDays(1), today(-1), today(0), today(1))) {
            var money = reportOf(date).path("money");
            collected += money.path("collectedMinor").asLong() + money.path("lateCollectedMinor").asLong();
            refunded += money.path("refundedMinor").asLong();
        }
        assertThat(new Retail(collected, refunded)).as("几天加起来与零售一致").isEqualTo(retailMoney().since(before));
        assertThat(collected).isEqualTo(amount);
        assertThat(refunded).isPositive();
    }

    private static LocalDate today(int offset) {
        return LocalDate.now(ZoneOffset.UTC).plusDays(offset);
    }

    private String status(String batch) {
        return sql.queryForObject("SELECT status FROM " + ind("fnb_order_batch") + " WHERE batch_no=?", String.class,
                batch);
    }

    private JsonNode signed(JsonNode preview, boolean acceptUncollected) throws Exception {
        var result = signDay(preview, acceptUncollected);
        assertThat(result.path("code").asInt()).as(result.toString()).isZero();
        return result.path("data").path("report");
    }

    /** 店员提出、另一位主管同意，把那天唯一没落定的一件留到下一天 */
    private void carry(JsonNode close, LocalDate next) throws Exception {
        var target = host.post("/biz/x/food/business-day/open", Map.of("businessDate", next.toString()), staff,
                host.key());
        var manager = colleague(role("biz:finance", "biz:order:view"), STORE);
        String closeNo = close.path("closeNo").asString();
        var issue = host.post("/biz/x/food/business-day/exception/list", Map.of("closeNo", closeNo), staff, host.key())
                .get(0);
        String exceptionNo = issue.path("exceptionNo").asString();
        var proposed = host.post("/biz/x/food/business-day/carry/create", Map.of("closeNo", closeNo, "exceptionNo",
                exceptionNo, "version", issue.path("version").asLong(), "ownerNo", manager.no(), "nextDayNo",
                target.path("dayNo").asString(), "reason", "明天接着查"), staff, host.key());
        host.post("/biz/x/food/business-day/carry/approve", Map.of("closeNo", closeNo, "exceptionNo", exceptionNo,
                "version", proposed.path("version").asLong()), manager.token(), host.key());
    }

    private JsonNode reportOf(LocalDate day) throws Exception {
        return host.post("/biz/x/food/business-day/report/get", Map.of("businessDate", day.toString(), "currency", "TWD"),
                staff, host.key());
    }
}
