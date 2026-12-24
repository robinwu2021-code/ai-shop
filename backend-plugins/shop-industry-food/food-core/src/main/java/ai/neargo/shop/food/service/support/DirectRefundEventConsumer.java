package ai.neargo.shop.food.service.support;

import ai.neargo.shop.event.PayloadOutboxConsumer;
import ai.neargo.shop.food.service.OrderExceptionService;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * 门店订单退款落账（{@code STORE_ORDER_REFUNDED}）→ 不是餐饮退菜发起的，记一条异常给店员（§2.3b）。
 *
 * <p>必达：丢了没有别处能补，所以走发件箱，失败会重投。只认餐饮的单。
 * 要问零售退款的最新结果，所以先挂起发件箱的事务。
 */
public class DirectRefundEventConsumer extends PayloadOutboxConsumer {
    static final String STORE_ORDER_REFUNDED = "STORE_ORDER_REFUNDED";

    private final ObjectProvider<OrderExceptionService> exceptions;
    private final ObjectProvider<PlatformTransactionManager> outboxManager;
    private final ObjectMapper json;

    /** @param outboxManager 发件箱所在库（基础能力库）的事务管理器 */
    public DirectRefundEventConsumer(ObjectProvider<OrderExceptionService> exceptions,
            ObjectProvider<PlatformTransactionManager> outboxManager, ObjectMapper json) {
        this.exceptions = exceptions;
        this.outboxManager = outboxManager;
        this.json = json;
    }

    @Override public String handlerId() { return "food-direct-refund"; }
    @Override public Set<String> eventTypes() { return Set.of(STORE_ORDER_REFUNDED); }
    @Override public boolean supports(String eventType) { return STORE_ORDER_REFUNDED.equals(eventType); }

    @Override
    protected void consume(String eventType, String body) {
        var payload = json.readTree(body);
        if (!DiningPaidEventConsumer.FOOD.equals(payload.path("caller").asString(null))) return;
        var outside = new TransactionTemplate(outboxManager.getObject());
        outside.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
        outside.executeWithoutResult(suspended -> exceptions.getObject().recordRefund(
                payload.path("entityNo").asString(null), payload.path("storeNo").asString(null),
                payload.path("storeOrderNo").asString(null), payload.path("refundNo").asString(null),
                payload.path("refundMinor").asLong(), payload.path("refundedMinorTotal").asLong(),
                payload.path("currency").asString(null), payload.path("refundOrderNo").asString(null)));
    }
}
