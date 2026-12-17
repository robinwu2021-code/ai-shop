package ai.neargo.shop.merchantbridge;

import ai.neargo.shop.user.policy.RegistrationMarkets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 商家登录人注册时落哪个地区（TDD-注册地区与三步建店 AC3，搬到 {@code mch_login.market}）：
 * 端上自报的地区只在 {@code shop.merchant.registration-markets} 内才算数，否则部署默认。
 */
@Component
public class MerchantSignupMarkets {

    private String defaultMarket = "CN";
    private String csv = "";

    @Value("${shop.merchant.default-market:CN}")
    public void setDefaultMarket(String market) {
        this.defaultMarket = market;
    }

    @Value("${shop.merchant.registration-markets:}")
    public void setRegistrationMarkets(String csv) {
        this.csv = csv;
    }

    /** 每次现算：两个 setter 的注入顺序不保证 */
    public String resolve(String requested) {
        return RegistrationMarkets.of(csv, defaultMarket).resolve(requested);
    }

    /** 没注入时（手工装配的测试）按缺省配置算 */
    public static String resolve(MerchantSignupMarkets markets, String requested) {
        return markets == null ? RegistrationMarkets.of("", "CN").resolve(requested) : markets.resolve(requested);
    }
}
