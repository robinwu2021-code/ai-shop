package ai.neargo.shop.food.scenario;

import org.junit.platform.launcher.LauncherSession;
import org.junit.platform.launcher.LauncherSessionListener;

/**
 * 778f7bc4a 起会员营销句柄必须显式绑定（主应用不连支付库）。餐饮测试的上下文各连各的主库，
 * 这里把它绑到「与本上下文主库同址同账号」的数据源：占位符由各上下文自己的 {@code spring.datasource.*}
 * 解析，登记器见到同址同账号直接沿用主句柄，不另开连接。已显式设置的不覆盖。
 */
public final class FoodTestMemberBinding implements LauncherSessionListener {
    @Override
    public void launcherSessionOpened(LauncherSession session) {
        set("shop.datasources.food-test-member.url", "${spring.datasource.url}");
        set("shop.datasources.food-test-member.username", "${spring.datasource.username:sa}");
        set("shop.datasources.food-test-member.password", "${spring.datasource.password:}");
        set("shop.modules.member-marketing.datasource", "food-test-member");
    }

    private static void set(String key, String value) {
        if (System.getProperty(key) == null) System.setProperty(key, value);
    }
}
