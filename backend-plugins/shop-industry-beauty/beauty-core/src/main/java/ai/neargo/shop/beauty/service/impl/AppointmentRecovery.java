package ai.neargo.shop.beauty.service.impl;

/**
 * 预约的后台清理（TDD-美业预约收口行业库 §2.2）：变更与资源占用同一事务提交，没有在途变更要补做；
 * 只把过期、没被认领的草稿标为过期。新约在同一事务里预留即确认，不留会过期的预留。
 */
public final class AppointmentRecovery {
    private static final int BATCH = 200;
    private final AppointmentPersistence db;

    public AppointmentRecovery(AppointmentPersistence db) {
        this.db = db;
    }

    public int scan() { return scanReport().completed(); }

    public RecoveryScanResult scanReport() {
        int expired = db.tx(() -> db.arrangements.expireDrafts(AppointmentPersistence.now(), BATCH));
        return new RecoveryScanResult(expired, expired, 0, 0);
    }
}
