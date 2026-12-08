package ai.neargo.shop.print.api;

import ai.neargo.shop.event.DomainEvent;

/** 告警解除：对象已有完成证据或已由补打覆盖。只在状态变化时发。 */
public record PrintAlertCleared(
        PrintScope scope,
        String alertKey,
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
        return "PRINT_ALERT_CLEARED";
    }
}
