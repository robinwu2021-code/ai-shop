package ai.neargo.shop.food.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * 餐饮只有结帐与退菜的 8 张表在交易库（TDD-餐饮点餐表换行业库）。套餐、加料与渠道餐牌绑定要和商品同一个事务，
 * 商品库与交易库绑同一个名字，也用这个句柄。别的表挂上来，分库后就写到没有那张表的库。
 */
class FoodTradeHandleGuardTest {
    private static final Pattern TRADE_HANDLE =
            Pattern.compile("ModuleDataSources\\.TRADE_|tradeTxManager|tradeDataSource|tradeSqlSessionFactory");
    private static final Pattern TRADE_MAPPER =
            Pattern.compile("interface\\s+\\w+\\s+extends\\s+TradeTableMapper\\s*<\\s*(\\w+)");

    @Test
    void onlyConfigurationClassesReachTheTradeHandle() throws IOException {
        var offenders = new TreeSet<String>();
        for (Path file : FoodSources.mainJavaFiles()) {
            if (!file.toString().replace('\\', '/').contains("/food/config/")
                    && TRADE_HANDLE.matcher(Files.readString(file)).find()) {
                offenders.add(file.getFileName().toString());
            }
        }
        assertThat(offenders).isEmpty();
    }

    @Test
    void tradeHandleCarriesOnlyCheckoutReturnAndProductTables() throws IOException {
        var entities = new TreeSet<String>();
        for (Path file : FoodSources.mainJavaFiles()) {
            Matcher matcher = TRADE_MAPPER.matcher(Files.readString(file));
            while (matcher.find()) {
                entities.add(matcher.group(1));
            }
        }
        assertThat(entities).containsExactlyInAnyOrder(
                "FnbSettlement", "FnbSettlementItem", "FnbChargeIntent", "FnbBusinessSharePlan",
                "FnbReturn", "FnbReturnItem", "FnbReturnAmendment", "FnbReturnAction",
                "FnbBundle", "FnbBundleGroup", "FnbBundleChoice", "FnbModifier", "FnbModifierComponent",
                "FnbMenuChannelBinding");
    }
}
