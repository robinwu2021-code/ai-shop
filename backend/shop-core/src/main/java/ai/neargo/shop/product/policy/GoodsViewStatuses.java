package ai.neargo.shop.product.policy;

/**
 * 商品对外的状态词：列表的 status 筛选入参与返回的 status 字段。
 *
 * <p>它不是库里的列，是由 {@code prd_goods.audit_status}（取值见 {@link GoodsKinds}）与 {@code on_sale} 推出来的：
 * 审核态优先，过审之后才分在售 / 已下架；库里的 AUDITING 对外叫 {@link #PENDING}（词典 §11）。
 * {@link #DRAFT}、{@link #REJECTED} 与审核状态同名，但各写各的 —— 库里的取值改了，对外的词不跟着变。
 */
public final class GoodsViewStatuses {

    /** 在售 */
    public static final String ON_SALE = "ON_SALE";
    /** 已下架 */
    public static final String OFF_SALE = "OFF_SALE";
    /** 待审 */
    public static final String PENDING = "PENDING";
    /** 已驳回 */
    public static final String REJECTED = "REJECTED";
    /** 草稿 */
    public static final String DRAFT = "DRAFT";
    /** 只作筛选入参：缺货，所有 SKU 的默认可售量都为 0 的商品 */
    public static final String OUT_OF_STOCK = "OUT_OF_STOCK";

    private GoodsViewStatuses() {
    }
}
