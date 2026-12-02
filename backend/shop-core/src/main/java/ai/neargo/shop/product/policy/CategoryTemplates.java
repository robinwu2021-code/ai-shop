package ai.neargo.shop.product.policy;

/** 平台类目的建品模板（{@code prd_category.template}）：决定建品页出哪几块、商品落成哪一档形态。 */
public final class CategoryTemplates {

    public static final String TEMPLATE_STANDARD = "STANDARD";
    public static final String TEMPLATE_FRESH = "FRESH";
    public static final String TEMPLATE_SERVICE = "SERVICE";
    public static final String TEMPLATE_VIRTUAL = "VIRTUAL";
    public static final String TEMPLATE_VOUCHER = "VOUCHER";

    private CategoryTemplates() {
    }
}
