package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobStatus;
import ai.neargo.job.api.TriggerType;
import ai.neargo.shop.food.job.DiningTransactionRecoveryJob;
import ai.neargo.shop.paybridge.LateCollectionReturnJob;
import ai.neargo.shop.paybridge.impl.OrderPaymentResultServiceImpl;
import ai.neargo.shop.spi.pay.PaymentPort;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

/** 先付后吃场景里别的整链没走到的步骤：下单卡住的购物车、关单以后钱才到、驳回与撤回退菜。 */
class FoodPrepaySceneNativeIT extends FoodPayFlowNativeSupport {
    @Override String payPolicy() { return "PREPAY"; }

    /** PF-05：下单时断线，车停在「提交中」；没留下单的，五分钟后放开，能再下 */
    @Test
    void cartStuckWhileOrderingIsReopened() throws Exception {
        String cart = staffCart(Map.of());
        String status = "SELECT status FROM " + ind("fnb_check_cart") + " WHERE cart_no=?";
        String stuck = "UPDATE " + ind("fnb_check_cart") + " SET status='SUBMITTING',submit_request_key='lost',"
                + "updated_at=? WHERE cart_no=?";
        // 这一栏存的是本机时区
        sql.update(stuck, LocalDateTime.now().minusMinutes(1), cart);
        run(DiningTransactionRecoveryJob.class);
        assertThat(sql.queryForObject(status, String.class, cart)).as("可能还在下，先不动").isEqualTo("SUBMITTING");
        sql.update(stuck, LocalDateTime.now().minusMinutes(6), cart);
        run(DiningTransactionRecoveryJob.class);
        assertThat(sql.queryForObject(status, String.class, cart)).isEqualTo("OPEN");

        var placed = submit(cart, Map.of("buyerNo", buyer().userNo(),
                "tableNo", host.table(staff).path("tableNo").asString()));
        collect(placed.path("subOrderNo").asString(), placed.path("amountMinor").asLong());
        acceptPaid(placed.path("batchNo").asString(), placed.path("subOrderNo").asString());
    }

    /** PF-06：顾客撤了单，付款才成功：不进厨房，钱原路退回，再推一次、再跑一次都不多退 */
    @Test
    void moneyArrivingAfterTheOrderIsCancelledGoesBack() throws Exception {
        var order = customerPlace();
        String root = order.placed().path("orderNo").asString();
        String batch = order.placed().path("batchNo").asString();
        String storeOrder = order.placed().path("subOrderNo").asString();
        long amount = order.placed().path("amountMinor").asLong();
        pay(settle(order), order.buyer());
        mp("/mp/x/food/batch/cancel", Map.of("batchNo", batch), order.buyer(), null);

        assertThat(nearPay.markPaid(root)).as("渠道收到钱").isNotNull();
        String payment = nearPay.outTradeNo(root).orElseThrow();
        String pushed = json.writeValueAsString(Map.of("eventType", "PAYMENT_SUCCEEDED",
                "eventId", "PAYMENT_SUCCEEDED|" + payment + "|2", "payOrderNo", payment, "outOrderNo", root,
                "bizType", PaymentPort.FOOD_CHECK, "currency", "TWD", "amountMinor", amount, "paidMinor", amount));
        // 推送入口只在接了独立支付服务时才装；这里照它原样建一个，回查走假支付方
        var results = context.getAutowireCapableBeanFactory().createBean(OrderPaymentResultServiceImpl.class);
        assertThat(results.receive(pushed).status()).isEqualTo("APPLIED");
        assertThat(results.receive(pushed).status()).as("重推不再记一笔").isEqualTo("IGNORED");
        String back = "SELECT COALESCE(SUM(amount_minor),0) FROM ord_payment WHERE store_order_no=?";
        assertThat(tradeSql().queryForObject(back, Long.class, storeOrder)).isEqualTo(amount);

        for (int round = 0; round < 2; round++) {
            run(LateCollectionReturnJob.class);
            assertThat(tradeSql().queryForObject(back, Long.class, storeOrder)).as("全额退回").isZero();
        }
        assertThat(storeOrderStatus(storeOrder)).isEqualTo("CANCELLED");
        assertThat(sql.queryForObject("SELECT status FROM " + ind("fnb_order_batch") + " WHERE batch_no=?",
                String.class, batch)).isEqualTo("CANCELLED");
        assertThat(dishesInKitchen(batch)).as("不进厨房").isZero();
    }

    /** PF-07、08：驳回、顾客撤回都不退钱、不停做；之后还能再退 */
    @Test
    void refusedAndWithdrawnReturnsKeepTheDishAndTheMoney() throws Exception {
        var order = customerPlace();
        String batch = order.placed().path("batchNo").asString();
        String storeOrder = order.placed().path("subOrderNo").asString();
        long amount = order.placed().path("amountMinor").asLong();
        collect(storeOrder, amount);
        acceptPaid(batch, storeOrder);
        cookFirstLine(batch);
        var before = retailMoney();

        String refused = ask(order, batch).path("returnNo").asString();
        assertThat(host.post("/biz/x/food/return/reject", Map.of("returnNo", refused, "version",
                sql.queryForObject("SELECT version FROM fnb_return WHERE return_no=?", Long.class,
                        refused), "reason", "native reject"), staff, host.key()).path("status").asString())
                .isEqualTo("REJECTED");
        assertThat(mp("/mp/x/food/return/get", Map.of("returnNo", refused), order.buyer(), null).path("status")
                .asString()).as("顾客看得到被驳回").isEqualTo("REJECTED");
        String withdrawn = ask(order, batch).path("returnNo").asString();
        assertThat(mp("/mp/x/food/return/cancel", Map.of("returnNo", withdrawn), order.buyer(), null).path("status")
                .asString()).isEqualTo("CANCELLED");
        assertThat(retailMoney().since(before).refunded()).isZero();
        assertThat(dishesInKitchen(batch)).isEqualTo(2);

        refundOneDish(batch, storeOrder, amount);
    }

    private JsonNode ask(CustomerOrder order, String batch) throws Exception {
        var mine = mp("/mp/x/food/batch/get", Map.of("batchNo", batch), order.buyer(), null);
        return mp("/mp/x/food/return/apply", Map.of("batchNo", batch, "lines", List.of(Map.of("sourceLineRef",
                mine.path("items").path(1).path("sourceLineRef").asString(), "quantity", 1)),
                "reason", "native return"), order.buyer(), null);
    }

    /** 单库跑时任务开关关着，任务没装进应用：照它原样建一个再跑；三库跑时用装好的那个 */
    private void run(Class<? extends JobHandler> job) {
        JobHandler handler = context.getBeansOfType(job).values().stream().findFirst().map(JobHandler.class::cast)
                .orElseGet(() -> context.getAutowireCapableBeanFactory().createBean(job));
        var result = handler.run(new JobInvocation("scene-" + handler.name(), TriggerType.MANUAL,
                LocalDate.now(ZoneOffset.UTC), Map.of()));
        assertThat(result.status()).as(result.toString()).isEqualTo(JobStatus.SUCCESS);
    }
}
