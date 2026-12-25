package ai.neargo.shop.gateway.core.config;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** 网关层配置的根（{@code shop.gateway}）：三端各一块，互不引用。 */
@ConfigurationProperties("shop.gateway")
public class GatewayProperties {

    /**
     * {@code strict}：用同一种存储的两端，Redis 或数据源指向同一处就启动失败。
     * {@code relaxed}（默认）：允许共用，本机开发与现有部署用它。
     */
    private String isolation = "relaxed";

    private GatewayEndProperties mp = new GatewayEndProperties();
    private GatewayEndProperties biz = new GatewayEndProperties();
    private GatewayEndProperties ops = new GatewayEndProperties();

    private RateLimit rateLimit = new RateLimit();

    /** 按端名取配置；不是三端之一（比如支付运营面）返回 null，调用方用自己的默认值。 */
    public GatewayEndProperties end(String name) {
        return switch (name) {
            case "mp" -> mp;
            case "biz" -> biz;
            case "ops" -> ops;
            default -> null;
        };
    }

    public RateLimit getRateLimit() {
        return rateLimit;
    }

    public void setRateLimit(RateLimit rateLimit) {
        this.rateLimit = rateLimit;
    }

    public String getIsolation() {
        return isolation;
    }

    public void setIsolation(String isolation) {
        this.isolation = isolation;
    }

    public GatewayEndProperties getMp() {
        return mp;
    }

    public void setMp(GatewayEndProperties mp) {
        this.mp = mp;
    }

    public GatewayEndProperties getBiz() {
        return biz;
    }

    public void setBiz(GatewayEndProperties biz) {
        this.biz = biz;
    }

    public GatewayEndProperties getOps() {
        return ops;
    }

    public void setOps(GatewayEndProperties ops) {
        this.ops = ops;
    }

    /** 按路径、按客户端 IP 限流（{@code shop.gateway.rate-limit}）。规则写在 application.yml，加一个地址就加一行。 */
    public static class RateLimit {
        private boolean enabled = true;
        private List<Rule> rules = List.of();

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public List<Rule> getRules() {
            return rules;
        }

        public void setRules(List<Rule> rules) {
            this.rules = rules;
        }
    }

    /**
     * 一条限流规则：同一个 IP 在 {@code window} 内最多访问 {@code path} {@code limit} 次，不分请求方法。
     *
     * @param path   地址，可以用 Spring 的路径模式
     * @param limit  次数，大于 0
     * @param window 时间窗，不写是一分钟
     */
    public record Rule(String path, int limit, @DefaultValue("1m") Duration window) {
    }
}
