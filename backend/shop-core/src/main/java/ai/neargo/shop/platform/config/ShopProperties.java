package ai.neargo.shop.platform.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.HashMap;
import java.util.Map;

/**
 * {@code shop.*} 配置。零硬编码原则的后端落点：皮肤名、开关、版本号都不写在代码里。
 */
@ConfigurationProperties(prefix = "shop")
public class ShopProperties {

    /** 默认皮肤，与 c-app 的 {@code data-skin} 取值一致：fresh / promo / mono / blue。 */
    private String defaultSkin = "fresh";

    /** 功能开关。一期 {@code points=false}（ADR-006：跨商家清算未定，打开即上线）。 */
    private Map<String, Boolean> features = new HashMap<>(Map.of("points", false));

    private String minAppVer = "1.0.0";

    private String serviceHours = "09:00-21:00";

    /** 商家端 iOS 下载地址。留空时隐藏入口。 */
    private MerchantApp merchantApp = new MerchantApp();

    /**
     * 微信客服（企业微信那款）的接入参数。<b>不是凭据</b> —— 客服链接本来就要发给买家看，
     * 放 env 只为分环境，与群机器人那条 webhook 的理由不同（那条 URL 本身就是凭据）。
     *
     * <p><b>空就是不发</b>：端上据此回落到 {@code open-type="contact"}，
     * 与 {@link MerchantApp} 那两档同一个口径 —— 缺配置时不发半截。
     */
    private KfChannel customerService = new KfChannel();

    public KfChannel getCustomerService() {
        return customerService;
    }

    public void setCustomerService(KfChannel customerService) {
        this.customerService = customerService;
    }

    public String getDefaultSkin() {
        return defaultSkin;
    }

    public void setDefaultSkin(String defaultSkin) {
        this.defaultSkin = defaultSkin;
    }

    public Map<String, Boolean> getFeatures() {
        return features;
    }

    public void setFeatures(Map<String, Boolean> features) {
        this.features = features;
    }

    public String getMinAppVer() {
        return minAppVer;
    }

    public void setMinAppVer(String minAppVer) {
        this.minAppVer = minAppVer;
    }

    public String getServiceHours() {
        return serviceHours;
    }

    public void setServiceHours(String serviceHours) {
        this.serviceHours = serviceHours;
    }

    public MerchantApp getMerchantApp() {
        return merchantApp;
    }

    public void setMerchantApp(MerchantApp merchantApp) {
        this.merchantApp = merchantApp;
    }

    /** 商家版 App 的下载地址。两档都可能为空 —— 空 = 这一档还没有，端上不显示 */
    /**
     * 微信客服接入参数（TDD-微信客服接入 §4.2）。
     *
     * @see #corpId 企业微信 CorpID。<b>必须与小程序绑定</b>，只是同主体还不够 ——
     *      没绑的表现是端上 {@code errCode 6}（corpId is not bound to current miniprogram）
     * @see #url   客服接入链接，取自企业微信后台 → 应用管理 → 微信客服 → 客服账号详情
     */
    // 不叫 CustomerService：以 Service 结尾的具体类型会被 ArchitectureTest.serviceMustBeInterface 当成没拆接口的服务
    public static class KfChannel {

        private String corpId = "";

        private String url = "";

        public String getCorpId() {
            return corpId;
        }

        public void setCorpId(String corpId) {
            this.corpId = corpId;
        }

        public String getUrl() {
            return url;
        }

        public void setUrl(String url) {
            this.url = url;
        }
    }

    public static class MerchantApp {

        private String ios = "";

        public String getIos() {
            return ios;
        }

        public void setIos(String ios) {
            this.ios = ios;
        }
    }
}
