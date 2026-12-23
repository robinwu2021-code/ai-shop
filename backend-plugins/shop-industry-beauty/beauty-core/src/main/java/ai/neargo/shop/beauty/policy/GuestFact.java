package ai.neargo.shop.beauty.policy;

/** 散客登记的当前事实；{@code userNo} 只在已认领时有值。 */
public record GuestFact(String guestNo, String status, String userNo, long revision) {
    /** 认领后的登记版本。 */
    public static final long CLAIMED_REVISION = 2;

    public boolean claimed() { return userNo != null; }
}
