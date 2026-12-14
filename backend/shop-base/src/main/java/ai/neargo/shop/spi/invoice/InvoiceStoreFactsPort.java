package ai.neargo.shop.spi.invoice;

/**
 * 发票侧对门店、主体陈述的事实（发票设置优化 S11、S12）。网关与商户域不能依赖发票模块，只走这里；
 * 发票模块没装时没有实现，调用方按现状处理（不拦、不改显示）。
 */
public interface InvoiceStoreFactsPort {

    /** 本店还没上传成功的发票数（上传积压：传送任务状态不是 SENT）。换主体前要清零（S11 {@code INVOICE_UNSENT}）。 */
    long unsent(String tenantNo, String entityNo, String storeNo);

    /**
     * 主体的电子发票状态（换主体预检里给新主体看）。
     *
     * @param eligible 按主体登记资料能开（核定使用统一发票且核准过）
     * @param active   已开通：营业人设定启用中，且有使用中通道账户（或旧版营业人凭据）
     */
    record EntityInvoice(boolean eligible, boolean active) {}

    EntityInvoice entityStatus(String tenantNo, String entityNo);

    /**
     * 本店此刻能不能开电子发票（S12）：有使用中账户、上传没暂停、本店本期有号码。
     *
     * @return {@code null} = 主体没开通电子发票（不适用，调用方按原口径）
     */
    Boolean issuable(String tenantNo, String entityNo, String storeNo);
}
