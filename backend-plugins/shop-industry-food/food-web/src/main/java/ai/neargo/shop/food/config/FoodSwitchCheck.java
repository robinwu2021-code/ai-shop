package ai.neargo.shop.food.config;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;

/**
 * 餐饮打开后，少开的开关在启动日志里逐条说明后果；只提示，不拦启动。
 * 门店设置、打印策略、定时任务是否启用在库里，这里看不到，见 docs/technical/餐饮-上线开关清单.md。
 */
public class FoodSwitchCheck {
    private static final Logger LOG = LoggerFactory.getLogger(FoodSwitchCheck.class);

    private record Switch(String key, String expected, String fallback, String consequence) { }

    /** expected 为空表示只要求有值；fallback 是代码里的默认值。 */
    private static final List<Switch> SWITCHES = List.of(
            new Switch("shop.outbox.sources.platform.mode", "unified", "legacy", "开台、下单会直接报错"),
            new Switch("shop.job.enabled", "true", "false", "补做任务全都不跑，先付的桌到时间也不会收"),
            new Switch("shop.job.internal-token", null, "", "定时任务进程调不进来，补做任务不跑"),
            new Switch("shop.print.enabled", "true", "false", "厨房单、加菜单、退菜单、结账单都不打印"),
            new Switch("shop.realtime.enabled", "true", "false", "店员设备收不到新单、催菜、呼叫的推送"),
            new Switch("shop.food.menu-publication-enabled", "true", "false", "餐牌发布不了，没有菜可点"),
            new Switch("shop.food.station-publication-enabled", "true", "false", "工位配置发布不了"),
            new Switch("shop.food.recipe-publication-enabled", "true", "false", "配方发布不了，开工不扣原料"),
            new Switch("shop.food.h5.table-url", null, "", "桌码只有编码，没有可以印的网址"),
            new Switch("shop.food.h5.return-origins", null, "", "顾客付完款不能自动回到订单页"),
            new Switch("shop.auth.otp.login-send-enabled", "true", "false", "顾客在手机浏览器里登录不了，不能先付"));

    /** 默认关的功能（FoodFeatures）：没有建表稿，打开前要先建表。 */
    private static final Map<String, String> FEATURES = new TreeMap<>(Map.ofEntries(
            Map.entry("business-close", "日结"), Map.entry("service-forms", "服务单"),
            Map.entry("fees", "堂食后付整桌附加费"), Map.entry("order-fees", "先付与外带的附加费、打包费、锅底"),
            Map.entry("delivery", "外送"), Map.entry("reservation-preorders", "订位预点"),
            Map.entry("operation-cases", "运营个案"), Map.entry("queue-notices", "排队通知"),
            Map.entry("offline-drafts", "离线点单"), Map.entry("service-entitlements", "服务权益"),
            Map.entry("channel", "外卖平台")));

    private final Environment environment;

    public FoodSwitchCheck(Environment environment) {
        this.environment = environment;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void report() {
        var missing = missing();
        if (!missing.isEmpty()) {
            LOG.warn("[餐饮] 有 {} 个开关没开：\n  {}", missing.size(), String.join("\n  ", missing));
        }
        var closed = closedFeatures();
        if (!closed.isEmpty()) {
            LOG.info("[餐饮] 没打开的功能 {} 项，接口回「本形态不可用」；打开前要先建表，键是 shop.food.<名>.enabled：{}",
                    closed.size(), String.join("、", closed));
        }
    }

    List<String> missing() {
        var result = new ArrayList<String>();
        for (var one : SWITCHES) {
            String actual = environment.getProperty(one.key(), one.fallback()).trim();
            if (one.expected() == null ? actual.isEmpty() : !one.expected().equalsIgnoreCase(actual)) {
                result.add(one.key() + (one.expected() == null ? " 没有配" : " 要设成 " + one.expected())
                        + "：" + one.consequence());
            }
        }
        return result;
    }

    List<String> closedFeatures() {
        var closed = new ArrayList<String>();
        FEATURES.forEach((name, label) -> {
            if (!environment.getProperty("shop.food." + name + ".enabled", Boolean.class, false))
                closed.add(name + " " + label);
        });
        return closed;
    }
}
