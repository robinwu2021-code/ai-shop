package ai.neargo.shop.arch;

import ai.neargo.shop.payclient.OpsFeeRuleAppService;
import ai.neargo.shop.payclient.OpsPayChannelAppService;
import ai.neargo.shop.payclient.OpsSettleInvoiceAppService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 主应用的生产装配：支付只经独立服务 near-pay（2026-12-03 起不再内嵌支付域，没有 {@code shop.pay.deployment} 开关）。
 *
 * <p>其余用例跑的也是这一套装配；这里单开一个上下文，按 81 / 166 的形状再关掉内嵌进销存，
 * 并钉住「不连支付库、没有支付域的 bean、下线的 SPI 报明确的不可用」。
 *
 * <p>⚠️ 必须换一个 H2 库名：加了 properties 就是另一个上下文缓存键，会把 schema-test.sql 再跑一遍，
 * 默认库名下种子撞主键（单独跑全绿、全量跑红）。
 */
@SpringBootTest(properties = {
        // 必须拿得到支付地址，否则网关的接入登记（IntegrationRegistry）在启动时就拒绝；与生产一致。
        // 这个测试只看装配，不真的调支付
        "shop.services.targets.PAY=http://127.0.0.1:8083",
        "spring.datasource.url=jdbc:h2:mem:shopstandalone;MODE=MySQL;"
                + "DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        // 2026-12-03 用户：支付与进销存都只用独立服务。不开内嵌进销存，与 81 / 166 一致
        "shop.inventory.enabled=false",
        "shop.inventory.stock-authority=PLATFORM",
})
@ActiveProfiles("test")
class PayStandaloneAssemblyTest {

    @Autowired
    private ApplicationContext ctx;

    @Test
    @DisplayName("★★★ 生产形态的上下文装得起来")
    void contextLoadsInStandaloneMode() {
        assertThat(ctx.getEnvironment().getProperty("shop.pay.deployment")).as("开关已删除").isNull();
        assertThat(ctx.getBeanDefinitionCount()).isGreaterThan(100);
    }

    @Test
    @DisplayName("★★★ 有远程实现的 ops 门面在 standalone 下都有实现 —— 缺一个就是上线即挂")
    void opsFacadesResolveToRemoteImpls() {
        /*
         * 断言的是**拿得到 bean**，不是拿到哪一个实现类：
         * 钉死实现类的话，将来某个门面改成两边共用一个实现，这一条会
         * 因为一次正确的重构而变红 —— 而它要防的是「一个都没有」。
         */
        for (Class<?> facade : new Class<?>[]{
                OpsFeeRuleAppService.class,
                OpsSettleInvoiceAppService.class}) {
            assertThat(ctx.getBeanNamesForType(facade))
                    .as(facade.getSimpleName() + " 在 standalone 下一个实现都没有。"
                            + "这正是 2026-09-02 上线即挂那次的形状")
                    .hasSize(1);
        }
    }

    @Test
    @DisplayName("★★★ standalone 下市场固定台湾；支付通道目录、结算类 SPI 报「本形态不可用」")
    void standaloneSpisAreExplicit() {
        var market = ctx.getBean(ai.neargo.shop.spi.pay.MarketPort.class);
        assertThat(market.all()).extracting(ai.neargo.shop.spi.pay.MarketPort.MarketBrief::market).containsExactly("TW");
        assertThat(market.find("CN")).get().extracting(ai.neargo.shop.spi.pay.MarketPort.MarketBrief::currency).isEqualTo("TWD");
        assertThat(market.find(" ")).isEmpty();
        var settle = ctx.getBean(ai.neargo.shop.spi.settle.SettlePort.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> settle.generateForOrder("O1"))
                .isInstanceOfSatisfying(ai.neargo.shop.common.BizException.class, e -> assertThat(e.errorCode())
                        .isEqualTo(ai.neargo.shop.common.ErrorCode.PAY_STANDALONE_UNAVAILABLE));
        var channels = ctx.getBean(ai.neargo.shop.spi.pay.PayChannelMasterPort.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> channels.payableChannels("TW"))
                .isInstanceOf(ai.neargo.shop.common.BizException.class);
    }

    @Test
    @DisplayName("★★★ 每个门面只有一个实现 —— 两个都装上时容器起不来，且报的是别的错")
    void noDuplicateImplementations() {
        for (Class<?> facade : new Class<?>[]{
                OpsFeeRuleAppService.class,
                OpsSettleInvoiceAppService.class}) {
            assertThat(ctx.getBeanNamesForType(facade))
                    .as(facade.getSimpleName() + " 有不止一个实现 —— "
                            + "两半的条件写重叠了（比如 standalone 那个忘了排除 matchIfMissing）")
                    .hasSize(1);
        }
    }

    @Test
    @DisplayName("★★★ standalone 下不连支付库：没有支付数据源、会话工厂、事务管理器")
    void noPayDatabaseInStandalone() {
        for (String name : new String[]{"payDataSource", "paySqlSessionFactory", "payTxManager", "payFlyway"}) {
            assertThat(ctx.containsBean(name)).as(name + " 在 standalone 下不该存在 —— 支付只经 near-pay 接口").isFalse();
        }
    }

    @Test
    @DisplayName("★★★ standalone 下没有内嵌支付实现：ai.neargo.shop.pay 下只有远程客户端（pay.client），接入守卫也不装")
    void noEmbeddedPayBeansInStandalone() {
        var leaked = new java.util.TreeSet<String>();
        for (String name : ctx.getBeanDefinitionNames()) {
            Class<?> type = ctx.getType(name);
            if (type == null) continue;
            String pkg = type.getName();
            // pay.client 是远程调用契约与远程实现（near-pay 的 HTTP 客户端），不是内嵌支付
            if (pkg.startsWith("ai.neargo.shop.pay.") && !pkg.startsWith("ai.neargo.shop.pay.client.")) {
                leaked.add(name + " -> " + pkg);
            }
        }
        assertThat(leaked).as("standalone 下还装了内嵌支付的 bean").isEmpty();
    }

    @Test
    @DisplayName("★★★ 不开内嵌进销存：没有 n_inventory 数据源")
    void noInventoryDatabase() {
        assertThat(ctx.containsBean("invDataSource")).isFalse();
    }
}
