package ai.neargo.shop.platform;

import ai.neargo.shop.spi.platform.MarketContactPolicyPort;

/**
 * 实例市场与联系人手机号的收集规则。<b>不管短信</b>：能不能发、走哪个渠道只看号码区号（{@code shop.sms.routes}，
 * TDD-短信按号码区号路由）。{@code smsVerificationEnabled} / {@code smsChannelReady} 只是把路由表投影到市场区号上给页面看。
 * 联系人数据从不当作身份证明。
 */
public interface MarketPhonePolicyService {
    record Policy(String market, String callingPrefix, boolean recordOnly,
                  boolean smsVerificationEnabled, boolean smsChannelReady, boolean marketEnabled) implements MarketContactPolicyPort.Policy {}
    /** 本实例服务的市场（{@code shop.merchant.default-market}） */
    Policy instancePolicy();
    Policy policy(String market);
    Policy validateContact(String market, String phone);
}
