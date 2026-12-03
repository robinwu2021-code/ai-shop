package ai.neargo.shop.food.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * F-0（交易库 n_trade_full 代码对齐方案 §4）：餐饮的交易旧表挂主库，交易句柄留给宿主设计表。
 * 餐饮主代码再引用交易句柄的数据源、会话工厂或事务管理器，切库后就会写到没有 {@code fnb_*} 的库，
 * 或在 MANDATORY 服务上找不到外层事务。某一簇改到设计表、要搬回交易句柄时，再在这里放行那一簇。
 */
class FoodTradeHandleGuardTest {
    private static final Pattern TRADE_HANDLE =
            Pattern.compile("ModuleDataSources\\.TRADE_|tradeTxManager|tradeDataSource|tradeSqlSessionFactory");

    /** 启动自检要在交易句柄上确认宿主商品、订单事实，这一处只读表结构，不碰 {@code fnb_*}。 */
    private static final String SCHEMA_CHECK = "@Qualifier(ModuleDataSources.TRADE_DATA_SOURCE) DataSource trade,";

    @Test
    void foodMainCodeDoesNotUseTheTradeHandle() throws IOException {
        Path main = Path.of("src/main/java");
        List<String> offenders;
        try (Stream<Path> files = Files.walk(main)) {
            offenders = files.filter(p -> p.toString().endsWith(".java")).filter(p -> {
                try {
                    return TRADE_HANDLE.matcher(Files.readString(p).replace(SCHEMA_CHECK, "")).find();
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            }).map(p -> main.relativize(p).toString()).sorted().toList();
        }
        assertThat(offenders).isEmpty();
    }
}
