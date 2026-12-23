package ai.neargo.shop.product.policy;

import ai.neargo.shop.spi.product.GoodsTypes;

/**
 * 商品行上几个枚举列的取值（生成实体不带常量，集中在这里）。
 * 审核状态是 {@code prd_goods.audit_status}，SKU 状态是 {@code prd_sku.status}。
 */
public final class GoodsKinds {

    /** 商品种类，取值以 {@link GoodsTypes} 为准（交易域也要用，放在 spi） */
    public static final String TYPE_NORMAL = GoodsTypes.NORMAL;
    public static final String TYPE_FRESH = GoodsTypes.FRESH;
    public static final String TYPE_SERVICE = GoodsTypes.SERVICE;
    public static final String TYPE_VIRTUAL = GoodsTypes.VIRTUAL;
    public static final String TYPE_CARD = GoodsTypes.CARD;

    /** 库存管控：跟随门店 / 强制开 / 强制关 */
    public static final String INV_INHERIT = "INHERIT";
    public static final String INV_ON = "ON";
    public static final String INV_OFF = "OFF";

    /** SKU 状态 */
    public static final String SKU_ACTIVE = "ACTIVE";
    public static final String SKU_DISABLED = "DISABLED";

    /** 服务交付要求的类型：岗位 / 资源 */
    public static final String REQUIREMENT_ROLE = "ROLE";
    public static final String REQUIREMENT_RESOURCE = "RESOURCE";

    public static final String SALE_NORMAL = "NORMAL";
    public static final String SALE_ACTIVITY_ONLY = "ACTIVITY_ONLY";

    /** 审核状态：草稿（不进待审队列，上不了架）/ 待审 / 已过审 / 已驳回 */
    public static final String DRAFT = "DRAFT";
    public static final String AUDITING = "AUDITING";
    public static final String APPROVED = "APPROVED";
    public static final String REJECTED = "REJECTED";

    private GoodsKinds() {
    }
}
