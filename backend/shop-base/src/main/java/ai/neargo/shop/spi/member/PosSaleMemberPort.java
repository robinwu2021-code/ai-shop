package ai.neargo.shop.spi.member;

/** The cashier presents a member number within the selected store's customer population. */
public interface PosSaleMemberPort {
    String requireUser(String tenant, String entity, String store, String memberNo);
    /** 这个会员的人档号；不是本店会员报找不到 */
    String requirePerson(String tenant, String entity, String store, String memberNo);
    boolean active(String tenant, String entity, String store, String memberNo);
}
