package ai.neargo.shop.invoice.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.invoice.InvoicePort.Scope;

/** B 端发票请求的作用域：租户与操作人取自登录态，主体取 {@code BizContext}，门店取 {@code X-Store-No}。 */
final class BizInvoiceScope {

    static final int MAX_STORE_NO = 32;

    private BizInvoiceScope() {
    }

    static Scope current() {
        var user = SecurityUtils.requireUser();
        String store = BizContext.requireStoreNo();
        // 门店号统一 32 位（发票设置优化 IS2）：发票各表与代办单的 store_no 都是 32，超长的不进库
        if (store.length() > MAX_STORE_NO) throw BizException.of(ErrorCode.BAD_REQUEST, "X-Store-No");
        return new Scope(user.tenantNo(), BizContext.requireMerchantNo(), store, user.userNo());
    }
}
