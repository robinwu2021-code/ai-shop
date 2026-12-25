package ai.neargo.shop.invoicebridge;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.OutboxConsumer;
import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.event.outbox.DeliveryResult;
import ai.neargo.shop.spi.invoice.InvoicePort;
import ai.neargo.shop.spi.trade.OrderEvents;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * 刷卡退款后的发票处理（P3 刷卡一期 T-10，详细设计 §9）：消费 {@code SUB_ORDER_REFUNDED}（终端退款经回查确认后才发），
 * 交 {@link InvoicePort#adjustForRefund} 作废或开折让。
 *
 * <p><b>开关 {@code shop.invoice.refund-adjust.enabled}，默认关</b>：作废与折让会上传财政部，测试环境以外不自动对外动真实发票。
 * 关着时不认领事件，订单详情里这笔退款的发票处理显示「待处理」，由人工在发票页作废或折让（原因写同一格式即被认出）。
 *
 * <p>幂等在发票域按退款号；outbox 重投与本消费者重试都安全。业务拒绝（折让超额、发票状态 / 期别不允许、税制未开通）
 * 重试也不会变：记日志跳过，留给人工。其余失败抛出，交 outbox 既有重试。
 */
@Component
public class InvoiceRefundAdjustConsumer implements OutboxConsumer {

    private static final Logger log = LoggerFactory.getLogger(InvoiceRefundAdjustConsumer.class);
    static final String SOURCE_TYPE = "SUB_ORDER";
    private static final String TENANT = "MAIN";
    private static final Set<ErrorCode> SKIP = Set.of(ErrorCode.INVOICE_ALLOWANCE_EXCEEDED,
            ErrorCode.INVOICE_STATE_INVALID, ErrorCode.INVOICE_VOID_PERIOD_CLOSED,
            ErrorCode.INVOICE_REGIME_NOT_ENABLED, ErrorCode.INVOICE_NOT_FOUND);

    private final InvoicePort invoices;
    private final boolean enabled;
    private final ObjectMapper json;

    @Autowired
    public InvoiceRefundAdjustConsumer(ObjectProvider<InvoicePort> invoices,
            @Value("${shop.invoice.refund-adjust.enabled:false}") boolean enabled, ObjectMapper json) {
        this(invoices.getIfAvailable(), enabled, json);
    }

    public InvoiceRefundAdjustConsumer(InvoicePort invoices, boolean enabled, ObjectMapper json) {
        this.invoices = invoices;
        this.enabled = enabled;
        this.json = json;
    }

    @Override
    public String handlerId() {
        return "invoice-refund-adjust";
    }

    @Override
    public boolean supports(String eventType) {
        return enabled && invoices != null && "SUB_ORDER_REFUNDED".equals(eventType);
    }

    /** 事件框架调的是这个方法，内部调 {@link #consume} 不经代理：不在这里也标，发票提交后补发的打印事件会因夹在外层主库事务里而发不出去 */
    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public DeliveryResult deliver(SysOutbox event) {
        return OutboxConsumer.super.deliver(event);
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void consume(SysOutbox event) {
        var refunded = json.readValue(event.getPayload(), OrderEvents.SubOrderRefunded.class);
        if (!refunded.subOrderNo().equals(event.getAggregateId())) {
            throw new IllegalArgumentException("Sub order identity mismatch");
        }
        var scope = new InvoicePort.Scope(TENANT, refunded.entityNo(), refunded.storeNo(), "SYSTEM");
        try {
            var done = invoices.adjustForRefund(scope, SOURCE_TYPE, refunded.subOrderNo(), refunded.refundNo(),
                    refunded.refundMinor(), refunded.refundedMinorTotal(), refunded.full());
            log.info("[invoice-refund-adjust] {} 退款 {} 发票处理 {} {}", refunded.subOrderNo(), refunded.refundNo(),
                    done.action(), done.allowanceNo() != null ? done.allowanceNo() : done.invoiceNo());
        } catch (BizException e) {
            if (!SKIP.contains(e.errorCode())) throw e;
            log.warn("[invoice-refund-adjust] {} 退款 {} 不能自动处理发票，留给人工：{}", refunded.subOrderNo(),
                    refunded.refundNo(), e.errorCode());
        }
    }
}
