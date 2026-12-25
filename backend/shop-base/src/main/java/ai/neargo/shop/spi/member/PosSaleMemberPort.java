package ai.neargo.shop.spi.member;

/** The cashier presents a member number within the selected store's customer population. */
public interface PosSaleMemberPort {
    /**
     * 这个会员的顾客账号；不是本店会员报找不到。
     *
     * @return 没有顾客账号（店员在柜台加的、本人还没登录过）时为 null：照样能选来结账，只是要认账号的优惠用不了
     */
    String userOf(String tenant, String entity, String store, String memberNo);
    /** 这个会员的人档号；不是本店会员、还没有顾客账号的都报找不到。储值用它 */
    String requirePerson(String tenant, String entity, String store, String memberNo);
    /** 此刻还是不是本店会员。没有顾客账号的也算，拉黑、删掉的不算 */
    boolean active(String tenant, String entity, String store, String memberNo);
}
