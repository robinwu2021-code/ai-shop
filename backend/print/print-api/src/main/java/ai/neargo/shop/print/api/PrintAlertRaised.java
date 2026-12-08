package ai.neargo.shop.print.api;

import ai.neargo.shop.event.DomainEvent;

/** 告警出现：对象进入失败、结果未知、过期或受阻（Pocket《05》6.4，替代原告警表的「开启」事件）。只在状态变化时发。 */
public record PrintAlertRaised(
        PrintScope scope,
        String alertKey,
        String alertType,
        String targetType,
        String targetNo,
        FrozenJson notificationPolicy)
        implements DomainEvent {
    public String aggregateType() {
        return "PRINT";
    }

    public String aggregateId() {
        return alertKey;
    }

    public String eventType() {
        return "PRINT_ALERT_RAISED";
    }
}
