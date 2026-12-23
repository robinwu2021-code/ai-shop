package ai.neargo.shop.storedvalue.service;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 储值开关。两个都默认关；查询、退回和补做不看开关，已经收进来的钱随时要能用、能退。
 *
 * @param confirmMinutes 顾客确认的有效期
 * @param confirmUrl     顾客确认页地址，付款号拼在末尾；为空时端上自己拼
 */
@ConfigurationProperties(prefix = "shop.stored-value")
public record StoredValueSettings(@DefaultValue("false") boolean rechargeEnabled,
                                  @DefaultValue("false") boolean paymentEnabled,
                                  @DefaultValue("5") int confirmMinutes,
                                  @DefaultValue("") String confirmUrl) {

    public void requireRecharge() {
        if (!rechargeEnabled) throw BizException.of(ErrorCode.SV_DISABLED);
    }

    public void requirePayment() {
        if (!paymentEnabled) throw BizException.of(ErrorCode.SV_DISABLED);
    }
}
