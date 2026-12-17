package ai.neargo.shop.gateway.biz;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.trade.api.biz.BizOfflineRecordController.RecordBody;
import org.springframework.stereotype.Component;

/** 仅提取记账 DTO 中通过校验的付款方式。旧码对照在双校验结束后移除。 */
@Component
public class OfflineRecordSelector implements ApiActionGuard.Selector {
    @Override
    public boolean supports(Object body) {
        return body instanceof RecordBody;
    }

    @Override
    public String name() {
        return "PAYMENT_METHOD";
    }

    @Override
    public String value(Object body) {
        return ((RecordBody) body).method();
    }

    @Override
    public String legacyPermission(Object body) {
        return "CASH".equals(value(body)) ? BizPerms.CASH_RECEIVE : BizPerms.PAY_OFFLINE_RECORD;
    }
}
