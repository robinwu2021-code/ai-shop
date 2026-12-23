package ai.neargo.shop.printbridge;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.event.OutboxConsumer;
import ai.neargo.shop.spi.trade.OrderEvents.StoreOrderRefunded;
import ai.neargo.shop.trade.order.printing.BusinessPrintFactService;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * 门店订单退款落帐后冻结退款小票事实（TDD-零售小票并入打印任务 §2.3）。
 *
 * <p>接在退款事件后面，不进结算链：事实写不进去只让这条事件重试，退款本身已经提交。
 * 同一个退款单号重放只得到同一条事实，打印中心再按事实号去重。
 */
@Component
public class StoreRefundReceiptConsumer implements OutboxConsumer.TimedPayloadConsumer {
    private static final String EVENT_TYPE = "STORE_ORDER_REFUNDED";
    private final BusinessPrintFactService facts;
    private final ObjectMapper json;
    private final TransactionTemplate tx;

    public StoreRefundReceiptConsumer(BusinessPrintFactService facts, ObjectMapper json,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager) {
        this.facts = facts;
        this.json = json;
        this.tx = new TransactionTemplate(manager);
    }

    @Override public String handlerId() { return "store-refund-receipt"; }

    @Override public boolean supports(String type) { return EVENT_TYPE.equals(type); }

    /** 事实写交易库 biz_print_fact（MANDATORY），所以开交易事务。 */
    @Override
    public void consumePayload(String storeOrderNo, String payload, Instant recordedAt) {
        var event = json.readValue(payload, StoreOrderRefunded.class);
        if (!event.aggregateId().equals(storeOrderNo))
            throw new IllegalArgumentException("Refund receipt event identity mismatch");
        tx.executeWithoutResult(status -> facts.recordStoreRefund(event, recordedAt));
    }
}
