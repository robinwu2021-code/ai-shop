package ai.neargo.shop.printbridge;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.event.OutboxConsumer;
import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.spi.trade.OrderEvents.StoreOrderRefunded;
import ai.neargo.shop.trade.order.printing.BusinessPrintFactService;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.ZoneId;

/**
 * 门店订单退款落帐后冻结退款小票事实（TDD-零售小票并入打印任务 §2.3）。
 *
 * <p>接在退款事件后面，不进结算链：事实写不进去只让这条事件重试，退款本身已经提交。
 * 同一个退款单号重放只得到同一条事实，打印中心再按事实号去重。
 */
@Component
public class StoreRefundReceiptConsumer implements OutboxConsumer {
    private static final String EVENT_TYPE = "STORE_ORDER_REFUNDED";
    private final BusinessPrintFactService facts;
    private final ObjectMapper json;

    public StoreRefundReceiptConsumer(BusinessPrintFactService facts, ObjectMapper json) {
        this.facts = facts;
        this.json = json;
    }

    @Override public String handlerId() { return "store-refund-receipt"; }

    @Override public boolean supports(String type) { return EVENT_TYPE.equals(type); }

    /** 事实写交易库 biz_print_fact（MANDATORY），所以开交易事务。 */
    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public void consume(SysOutbox row) {
        var event = json.readValue(row.getPayload(), StoreOrderRefunded.class);
        if (!event.aggregateId().equals(row.getAggregateId()) || !event.aggregateType().equals(row.getAggregateType()))
            throw new IllegalArgumentException("Refund receipt event identity mismatch");
        facts.recordStoreRefund(event, row.getCreatedAt().atZone(ZoneId.systemDefault()).toInstant());
    }
}
