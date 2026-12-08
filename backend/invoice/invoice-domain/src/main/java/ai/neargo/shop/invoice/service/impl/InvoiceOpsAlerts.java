package ai.neargo.shop.invoice.service.impl;

import ai.neargo.shop.spi.notify.OpsAlertPort;
import ai.neargo.shop.spi.notify.OpsAlertPort.InvoiceAttention;
import ai.neargo.shop.spi.platform.OpsStaffPort;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 发票模块要人处理的事 → 运营站内消息（TDD-发票中等项 §2.1）。
 *
 * <p>调用点在原有固定关键字日志旁边，日志照旧。收件人是有发票查看权限、数据范围含该主体的运营；
 * 同一件事同一天每人只收一条（去重键含 UTC 日期）。告警是尽力而为：发不出去只记一行，不影响业务。
 * 在事务里触发的，等事务结束（提交或回滚）之后再发：不在持锁期间调通知模块；而金钥取不到、账号暂停这类告警
 * 恰恰发生在随后要回滚的请求里，只在提交后发就会丢。
 */
@Component
public class InvoiceOpsAlerts {

    private static final Logger log = LoggerFactory.getLogger(InvoiceOpsAlerts.class);
    static final String PERM = "finance:invoice:read";
    static final String LINK = "/e-invoices";

    private final ObjectProvider<OpsAlertPort> port;
    private final ObjectProvider<OpsStaffPort> staff;
    private Clock clock = Clock.systemUTC();

    @Autowired
    public InvoiceOpsAlerts(ObjectProvider<OpsAlertPort> port, ObjectProvider<OpsStaffPort> staff) {
        this.port = port;
        this.staff = staff;
    }

    InvoiceOpsAlerts(ObjectProvider<OpsAlertPort> port, ObjectProvider<OpsStaffPort> staff, Clock clock) {
        this(port, staff);
        this.clock = clock;
    }

    /**
     * @param code     事件码，与日志关键字同名
     * @param entityNo 开票主体；与主体无关时为空，发给所有有发票查看权限的运营
     * @param subject  出事的对象（门店、发票号、期别……）
     * @param detail   补充说明，不含密钥与厂商原文
     */
    public void raise(String code, String entityNo, String subject, String detail) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    send(code, entityNo, subject, detail);
                }
            });
        } else {
            send(code, entityNo, subject, detail);
        }
    }

    private void send(String code, String entityNo, String subject, String detail) {
        try {
            var alerts = port.getIfAvailable();
            var directory = staff.getIfAvailable();
            if (alerts == null || directory == null) return;
            List<String> receivers = entityNo == null || entityNo.isBlank() ? directory.staffNosWithPerm(PERM)
                    : directory.staffNosWithPermForEntity(PERM, entityNo);
            if (receivers == null || receivers.isEmpty()) {
                log.warn("INVOICE_ALERT_NO_RECEIVER code={} entity={}", code, entityNo);
                return;
            }
            String dedup = dedupKey(code, subject, LocalDate.now(clock));
            alerts.invoiceAttention(new InvoiceAttention(code, entityNo, subject, detail, dedup), receivers, LINK);
        } catch (RuntimeException e) {
            log.warn("INVOICE_ALERT_FAILED code={} error={}", code, e.getClass().getSimpleName());
        }
    }

    /** {@code IVC:} + 摘要前 40 位；适配器再拼收件人，总长在 {@code msg_message.dedup_key} 的 128 以内。 */
    static String dedupKey(String code, String subject, LocalDate day) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((code + "|" + subject + "|" + day).getBytes(StandardCharsets.UTF_8));
            return "IVC:" + HexFormat.of().formatHex(digest).substring(0, 40);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
