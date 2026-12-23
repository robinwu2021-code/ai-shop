package ai.neargo.shop.pay.entitlement.dto;

import java.util.List;
import java.time.Instant;
import ai.neargo.shop.spi.entitlement.ContractChecks;

/** Lifecycle sweep results and expiry reminders; no internal ledger or authorization facts. */
public final class LifecycleViews {
    private LifecycleViews() { }
    public record ExpireResult(int changed) { }
    public record ExpiryReminder(String instanceNo, String userNo, Instant effectiveUntil) {
        public ExpiryReminder {
            ContractChecks.id(instanceNo); ContractChecks.id(userNo); ContractChecks.present(effectiveUntil);
        }
    }
    public record ReminderPage(List<ExpiryReminder> records, long nextId) {
        public ReminderPage {
            records = List.copyOf(ContractChecks.present(records));
            ContractChecks.require(records.size() <= 100 && nextId >= 0);
        }
    }
}
