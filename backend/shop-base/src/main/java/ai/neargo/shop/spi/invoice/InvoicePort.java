package ai.neargo.shop.spi.invoice;

import java.util.Optional;

/**
 * 行业结账后开发票的唯一入口（ADR-063，TDD-发票模块 §2.2）。
 *
 * <p><b>为什么只收来源单号、不收金额明细</b>：金额由发票域经 {@link InvoiceSourcePort} 向来源所有者读冻结事实。
 * 让调用方把明细递进来，等于让收银端决定发票开多少钱 —— 与「不接受调用方自报价格」同一条规矩。
 *
 * <p>同一来源单同时只有一张有效发票：重复调用返回原发票，不再取号。
 */
public interface InvoicePort {

    InvoiceReceipt issue(Scope scope, String sourceType, String sourceNo, Buyer buyer);

    Optional<InvoiceReceipt> activeOf(Scope scope, String sourceType, String sourceNo);

    /**
     * 付款前预存买受人（收银员问过载具 / 统编之后）。格式按主体开通的税制校验，不合规当场拒绝；
     * 同一来源再记一次以最后一次为准。
     */
    void rememberBuyer(Scope scope, String sourceType, String sourceNo, Buyer buyer);

    /** 付款前预存的买受人（{@link #rememberBuyer}）；没存过为空。门店零售单据此显示 {@code buyerSet}、判买受人是否已定。 */
    Optional<Buyer> rememberedBuyer(Scope scope, String sourceType, String sourceNo);

    /**
     * 付款成功后的自动开票：主体开通了税制且打开「自动开立」才开，用预存买受人（没有则一般消费者）。
     * 没开通 / 没打开时返回空，不是错误。每次调用自成一个事务。
     */
    Optional<InvoiceReceipt> issueIfAutomatic(Scope scope, String sourceType, String sourceNo);

    /**
     * 同步上传（TDD-发票模块 §25）：开立已提交后，把这张票待传的任务当场送服务商。
     * 没开 {@code shop.invoice.transmission.sync} 时什么都不做；失败不抛，任务留给重试。
     */
    default void uploadNow(Scope scope, String invoiceNo) {
    }

    /**
     * 刷卡退款后的发票处理（P3 刷卡一期 T-10，详细设计 §9）：本期全额退款且发票可作废 → 作废；跨期、已有折让或部分退款
     * → 按本笔退款额开折让。没有有效发票（没开过或已作废）→ {@link RefundAdjustment#NONE}，不是错误。
     * 先退款、后按净收开的票，这笔已经扣在票里，也是 {@link RefundAdjustment#NONE}（发票-部分退款后开票方案 §4）。
     *
     * <p><b>按退款号幂等</b>：作废原因 / 折让原因写成 {@link RefundAdjustment#reason}，同一退款号再调直接返回上次的结果，
     * 不再作废或开第二张折让（退款号与 {@code REFUND_SUCCEEDED|<refundNo>|1} 事件号一一对应）。
     * 业务拒绝（折让超额、发票状态不允许）原样抛出，由调用方决定跳过还是重试。
     *
     * @param refundMinor 这一笔退了多少
     * @param refundedThroughMinor 退完这一笔，这张单一共退了多少
     */
    RefundAdjustment adjustForRefund(Scope scope, String sourceType, String sourceNo, String refundNo,
            long refundMinor, long refundedThroughMinor, boolean full);

    /**
     * 这笔退款已做的发票处理；还没做为空，来源没有任何发票、或开票时已经扣掉的为 {@link RefundAdjustment#NONE} 动作。
     * 订单详情据此显示。
     *
     * @param refundedThroughMinor 退完这一笔，这张单一共退了多少
     */
    Optional<RefundAdjustment> refundAdjustment(Scope scope, String sourceType, String sourceNo, String refundNo,
            long refundedThroughMinor);

    /**
     * @param action VOIDED 已作废原发票 / ALLOWANCE 已开折让 / NONE 没有要处理的
     */
    record RefundAdjustment(String action, String invoiceNo, String allowanceNo) {
        public static final String VOIDED = "VOIDED", ALLOWANCE = "ALLOWANCE", NONE = "NONE";

        public static RefundAdjustment none() {
            return new RefundAdjustment(NONE, null, null);
        }

        /** 作废 / 折让原因，也是幂等键：发票上看得懂，又能按它找回 */
        public static String reason(String refundNo) {
            return "刷卡退款 " + refundNo;
        }
    }

    /**
     * 门店开票设定（TDD-统一订单与开票资料 AC11）：自订行的默认课税别与开票时机。没设过返回
     * {@code (null, MANUAL)}，不是错误。
     */
    StoreSettings storeSettings(Scope scope);

    /** 快捷收款默认项按门店品项顺序取首个启用项，未配置时不推断税别。 */
    default Optional<StoreItem> defaultStoreItem(Scope scope) {
        return Optional.empty();
    }

    /** 本店的一个常用品项（含已停用的，调用方按 {@code enabled} 判）；不存在或别店的为空。 */
    Optional<StoreItem> storeItem(Scope scope, String storeItemNo);

    /**
     * @param defaultTaxType 自订行没填课税别时用的默认值：TAXABLE / ZERO_RATED / EXEMPT；null = 不带默认（待补）
     * @param invoiceTiming  ON_PAID 付清且资料齐自动开 / MANUAL 手动 / LATER 稍后再补
     */
    record StoreSettings(String defaultTaxType, String invoiceTiming) {
        public static final String ON_PAID = "ON_PAID";
        public static final String MANUAL = "MANUAL";
    }

    /** @param taxType TAXABLE / ZERO_RATED / EXEMPT */
    record StoreItem(String storeItemNo, String name, String taxType, boolean enabled) {}

    /** 谁在哪家店开票。主体与门店由调用方从已鉴权的上下文取，不从请求体取。 */
    record Scope(String tenantNo, String entityNo, String storeNo, String actorNo) {}

    /**
     * 买受人选择。四种形态：一般消费者（全空）、打统编（taxId）、存载具（carrierType + carrierId）、捐赠（donateCode）。
     * 合法组合与格式由税制校验，这里不判。
     */
    record Buyer(String taxId, String name, String carrierType, String carrierId, String donateCode) {
        public static Buyer consumer() {
            return new Buyer(null, null, null, null, null);
        }
    }

    record InvoiceReceipt(
            String invoiceNo,
            String regimeCode,
            String fiscalNumber,
            String periodCode,
            String randomCode,
            String status,
            boolean printMark,
            String currency,
            long totalMinor) {}
}
