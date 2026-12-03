package ai.neargo.shop.platform.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.notify.SmsRouting;
import ai.neargo.shop.spi.platform.SmsAdmissionPort;
import org.springframework.stereotype.Component;

/** 能不能给这个号码发短信：只看号码区号在路由表里有没有已就绪的渠道，与市场无关（TDD-短信按号码区号路由） */
@Component
public class SmsAdmissionPortImpl implements SmsAdmissionPort {
    private final SmsRouting routing;

    public SmsAdmissionPortImpl(SmsRouting routing) {
        this.routing = routing;
    }

    @Override
    public void requireSmsEnabled(String phone) {
        if (routing.readyChannelOf(phone).isEmpty()) throw BizException.of(ErrorCode.SMS_VERIFICATION_DISABLED);
    }
}
