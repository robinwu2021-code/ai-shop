package ai.neargo.shop.product.policy;

/** 商品行上几个枚举列的取值（生成实体不带常量，集中在这里）。 */
public final class GoodsKinds {

    public static final String TYPE_FRESH = "FRESH";
    public static final String TYPE_SERVICE = "SERVICE";

    public static final String SALE_NORMAL = "NORMAL";
    public static final String SALE_ACTIVITY_ONLY = "ACTIVITY_ONLY";

    /** 审核状态：草稿（不进待审队列，上不了架）/ 待审 / 已过审 */
    public static final String DRAFT = "DRAFT";
    public static final String AUDITING = "AUDITING";
    public static final String APPROVED = "APPROVED";

    private GoodsKinds() {
    }
}
