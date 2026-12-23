package ai.neargo.shop.product.policy;

/** SKU 条码 {@code prd_sku_barcode} 几个枚举列的取值（生成实体不带常量，集中在这里）。 */
public final class SkuBarcodes {

    /** 状态 {@code status}：在用 / 停用 */
    public static final String ACTIVE = "ACTIVE";
    public static final String DISABLED = "DISABLED";

    /** 包装层级 {@code pack_level}：单品码 / 中包码 / 箱码。只有单品码能当主码 */
    public static final String UNIT = "UNIT";
    public static final String INNER = "INNER";
    public static final String CASE = "CASE";

    /** 来源 {@code source}：商家录入 */
    public static final String SOURCE_MANUAL = "MANUAL";

    /** 入参校验用：包装层级、码制 {@code barcode_type} 允许的取值 */
    public static final String PACK_LEVELS = UNIT + "|" + INNER + "|" + CASE;
    public static final String TYPES = "EAN13|UPC|ITF14|STORE|PLU";

    private SkuBarcodes() {
    }
}
