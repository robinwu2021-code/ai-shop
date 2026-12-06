package ai.neargo.shop.spi.invoice;

/**
 * 主体能不能开电子发票（台湾发票 P1 S8，IV1）。发票模块不能 import 商户域，读主体登记资料只走这里。
 *
 * <p>事实来自主体档案：发票使用类型（{@code mch_entity.invoice_usage}，由 near-pay 主体审核通过后投影回写）、
 * 卖方统编与名称（{@code pay_registration_no}、{@code name}）、支付侧核准状态。本端口只陈述事实与结论，
 * 拦不拦由调用方的开关决定（{@link Eligibility#permits(boolean)}）。
 */
public interface InvoiceEligibilityPort {

    /** 核定使用统一发票（公司、行号） */
    String UNIFORM_INVOICE = "UNIFORM_INVOICE";
    /** 核定免用（公司、行号，开收据） */
    String EXEMPT_SMALL = "EXEMPT_SMALL";
    /** 未办税籍的个人，不开 */
    String NONE_NATURAL_PERSON = "NONE_NATURAL_PERSON";

    /** 不可开的原因（{@code data.detail}） */
    String NOT_DECLARED = "NOT_DECLARED";
    String NATURAL_PERSON = "NATURAL_PERSON";
    String NOT_APPROVED = "NOT_APPROVED";

    /** 主体不存在时返回 {@code canIssue=false, reason=NOT_APPROVED}，不抛错。 */
    Eligibility of(String tenantNo, String entityNo);

    /**
     * @param invoiceUsage 发票使用类型；{@code null} = 未申报
     * @param sellerTaxId  卖方统编（主体登记的 8 位统编）；个人或未核准为空
     * @param sellerName   主体名称
     * @param canIssue     按资料能否开立：核准过且核定使用统一发票
     * @param reason       不能开时的原因：{@link #NOT_APPROVED} / {@link #NOT_DECLARED} / {@link #EXEMPT_SMALL} /
     *                     {@link #NATURAL_PERSON}；能开时为空
     */
    record Eligibility(String invoiceUsage, String sellerTaxId, String sellerName, boolean canIssue, String reason) {

        public static Eligibility notApproved() {
            return new Eligibility(null, null, null, false, NOT_APPROVED);
        }

        /** 拦截开关关闭时一律放行；打开时只放行 {@link #canIssue}。 */
        public boolean permits(boolean enforce) {
            return !enforce || canIssue;
        }
    }
}
