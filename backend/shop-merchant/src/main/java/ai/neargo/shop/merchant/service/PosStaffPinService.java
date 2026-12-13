package ai.neargo.shop.merchant.service;

/** Employee PIN credentials and the business entity's lock-screen policy. */
public interface PosStaffPinService {
    record Scope(String tenant, String entity, String store, String subjectKind, String actor) {}
    record Status(boolean available, boolean configured, boolean enabled) {}
    enum Outcome { SAVED, MATCH, WRONG, LOCKED, NOT_SET, CURRENT_REQUIRED, WEAK, UNAVAILABLE, DISABLED }
    record Result(Outcome outcome, Integer remaining, Long lockedUntilMs) {
        public static Result of(Outcome outcome) { return new Result(outcome, null, null); }
    }

    Status status(Scope scope);

    /**
     * 员工名册用：本店要不要员工设 PIN（主体开了锁屏且服务端配了 pepper），以及已设 PIN 的商家账号号。
     * <b>只回账号号，不回哈希</b>（TDD-手持收银机离线同步-第一批 D2）。
     */
    record StorePins(boolean required, java.util.Set<String> configuredAccounts) {}

    StorePins storePins(String tenant, String entity, String store);

    /**
     * 离线核验资料（06 号契约 §6.6 第 3 点）：PBKDF2-SHA256，按商家帐号号。上线前设的 PIN 没有这份，不在结果里。
     * 只给名册在「PIN 开着、本店已绑定的设备」时下发；调用方负责这两个条件。
     */
    record OfflinePin(String hash, String salt, int iterations) {
        public static final String ALGO = "PBKDF2-SHA256";
    }

    java.util.Map<String, OfflinePin> offlinePins(String tenant, String entity, String store);
    boolean enabled(Scope scope);
    void setEnabled(Scope scope, boolean enabled);
    Result save(Scope scope, String newPin, String currentPin);
    Result verify(Scope scope, String pin);

    /**
     * 店长授权用（06 号契约 §6.1 manager-grants）：这个商家帐号在本店设的 PIN 对不对。
     * <b>不动本表的失败计数与锁定</b>（§6.6 第 4 点：授权接口另有计数）；没 pepper、没设都算不对。
     * 老板的 PIN 行记在 USR+userNo 下，员工记在 MCH+mchAccountNo 下，两种都认。
     */
    boolean matchesAccount(String tenant, String entity, String store, String mchAccountNo, String pin);

    /** Called only after the caller consumes a scoped recovery grant in the same transaction. */
    Result reset(Scope scope, String newPin);

    static boolean weak(String pin) {
        return pin.equals("1234") || pin.equals("4321") || pin.chars().distinct().count() == 1;
    }
}
