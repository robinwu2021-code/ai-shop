package ai.neargo.shop.common.pricing;

/** Tax eligibility is independent of participation in promotions; unknown is never zero-rated. */
public enum TaxClass {
    STANDARD, ZERO_RATED, EXEMPT, OUT_OF_SCOPE, UNKNOWN;

    /** 发票口径（TAXABLE / ZERO_RATED / EXEMPT）换成商品口径；没有或不认得的回 null。全仓只此一份对照 */
    public static TaxClass ofTaxType(String taxType) {
        return switch (taxType) {
            case "TAXABLE" -> STANDARD;
            case "ZERO_RATED" -> ZERO_RATED;
            case "EXEMPT" -> EXEMPT;
            case null, default -> null;
        };
    }
}
