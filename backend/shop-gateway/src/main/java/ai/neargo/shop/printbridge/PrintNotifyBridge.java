package ai.neargo.shop.printbridge;

import ai.neargo.shop.spi.printing.*;

import ai.neargo.shop.event.OutboxConsumer;
import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.event.outbox.OutboxLease;
import ai.neargo.shop.message.MessageService;
import ai.neargo.shop.message.notify.PushSender;
import ai.neargo.shop.print.api.PrintBatchResolved;
import ai.neargo.shop.print.api.PrintHashes;
import ai.neargo.shop.print.api.PrintAlertCleared;
import ai.neargo.shop.print.api.PrintAlertRaised;
import ai.neargo.shop.spi.printing.PrintNotificationRecipientsPort;
import ai.neargo.shop.spi.user.MerchantStaffPort;
import ai.neargo.shop.print.api.PrintScope;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import tools.jackson.databind.ObjectMapper;

import java.util.HashSet;
import java.util.Set;

@ConditionalOnProperty(
        name = "shop.print.enabled",
        havingValue = "true")
@Component
public class PrintNotifyBridge implements OutboxConsumer {
    private final MessageService messages;
    private final PrintNotificationRecipientsPort recipients;
    private final PushSender push;
    private final ObjectMapper json;

    public PrintNotifyBridge(
            MessageService m, PrintNotificationRecipientsPort r, PushSender p, ObjectMapper j) {
        messages = m;
        recipients = r;
        push = p;
        json = j;
    }

    public String handlerId() {
        return "print-notify";
    }

    /** 只发打印提醒：提交后收，不进发件箱（ADR-067）。 */
    @Override
    public boolean afterCommitOnly() {
        return true;
    }

    private static final Set<String> TYPES =
            Set.of("PRINT_BATCH_RESOLVED", "PRINT_ALERT_RAISED", "PRINT_ALERT_CLEARED");

    public boolean supports(String type) {
        return TYPES.contains(type);
    }

    /** MQ 队列按这些事件类型绑定（ADR-067）。 */
    @Override
    public Set<String> eventTypes() {
        return TYPES;
    }

    public void consume(SysOutbox row) {
        PrintScope scope;
        String title, body, target;
        boolean sendPush = false;
        boolean sendInApp = false;
        var roleKeys = new HashSet<String>();
        roleKeys.add("STORE_MANAGER");
        if (row.getEventType().equals("PRINT_BATCH_RESOLVED")) {
            var e = json.readValue(row.getPayload(), PrintBatchResolved.class);
            scope = e.scope();
            target = e.batchNo();
            var p = json.readTree(e.notificationPolicy().canonicalJson());
            if (!p.path("onBatchResolved").asBoolean(false)) return;
            roleKeys.clear();
            // 完成通知照旧只给店长：策略里加的店员、餐饮角色是为了出错时有人处理，每印完一批都通知就太吵
            p.path("recipientRoleKeys").forEach(n -> roleKeys.add(n.asText()));
            roleKeys.remove(MerchantStaffPort.ROLE_CLERK);
            // 印好了只记站内信：同一份通道设定管着出错提醒，跟着推的话每张厨房单都会响一次
            for (var n : p.path("channels")) if (n.asText().equals("IN_APP")) sendInApp = true;
            title =
                    e.resolvedStatus().equals("REPLACEMENT_RESOLVED")
                            ? "打印问题已由补票解决"
                            : e.batchKind().equals("REPRINT")
                                    ? "补打已完成"
                                    : e.batchKind().equals("EXTRA") ? "加印已完成" : "打印已完成";
            body = "批次 " + target + " 已有明确完成证据，可在打印任务中查看。";
        } else if (row.getEventType().equals("PRINT_ALERT_RAISED")) {
            var e = json.readValue(row.getPayload(), PrintAlertRaised.class);
            scope = e.scope();
            target = e.targetNo();
            var policy = json.readTree(e.notificationPolicy().canonicalJson());
            if (!policy.path("onIncident").asBoolean(false)) return;
            roleKeys.clear();
            policy.path("recipientRoleKeys").forEach(n -> addIncidentRole(roleKeys, n.asText()));
            for (var n : policy.path("channels")) {
                if (n.asText().equals("PUSH")) sendPush = true;
                if (n.asText().equals("IN_APP")) sendInApp = true;
            }
            title = "打印异常待处理";
            body = "任务或设备 " + target + " 需要核实，请查看打印中心。";
        } else {
            var e = json.readValue(row.getPayload(), PrintAlertCleared.class);
            scope = e.scope();
            target = e.targetNo();
            var policy = json.readTree(e.notificationPolicy().canonicalJson());
            if (!policy.path("onIncident").asBoolean(false)) return;
            roleKeys.clear();
            policy.path("recipientRoleKeys").forEach(n -> addIncidentRole(roleKeys, n.asText()));
            for (var n : policy.path("channels")) {
                if (n.asText().equals("PUSH")) sendPush = true;
                if (n.asText().equals("IN_APP")) sendInApp = true;
            }
            title = "打印异常已解决";
            body = "任务或设备 " + target + " 已恢复或已处置。";
        }
        if (!sendInApp && !sendPush) return;
        String link =
                "/pages/print-center/index?storeNo="
                        + java.net.URLEncoder.encode(
                                scope.storeNo(), java.nio.charset.StandardCharsets.UTF_8);
        for (String receiver : recipients.recipients(scope, roleKeys)) {
            OutboxLease.check();
            if (sendInApp) {
                messages.pushTo(
                    "STAFF",
                    receiver,
                    MessageService.SYSTEM,
                    title,
                    body,
                    link,
                    "PRINT:" + PrintHashes.sha256(row.getEventNo() + ":" + receiver));
            }
            if (sendPush) {
                OutboxLease.check();
                push.notify("STAFF", receiver, title, body, link);
            }
        }
    }

    /** 出错要有人处理：餐饮的店长、收银员角色码不同，也算「店长」「店员」。 */
    private static void addIncidentRole(Set<String> keys, String role) {
        keys.add(role);
        if (role.equals("STORE_MANAGER") || role.equals(MerchantStaffPort.ROLE_MANAGER))
            keys.add(MerchantStaffPort.ROLE_FOOD_MANAGER);
        if (role.equals(MerchantStaffPort.ROLE_CLERK)) keys.add(MerchantStaffPort.ROLE_FOOD_CASHIER);
    }
}
