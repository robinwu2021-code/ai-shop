package ai.neargo.shop.food.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Q3 方案 A（TDD-餐饮域迁移新库 §8）：门店策略行在行业库，只有行业事务里的操作能拿它当门店锁。
 * 订单侧（主库事务）锁它，行业库分库后既串不住、又会去等行业事务；订单侧改靠限售规则行与认领行的锁。
 */
class FoodStorePolicyLockGuardTest {
    /** 在行业事务里锁门店策略行的服务：营业日历、排队。 */
    private static final List<String> INDUSTRY_SIDE = List.of(
            "ai/neargo/shop/food/mapper/FoodMappers.java",
            "ai/neargo/shop/food/service/impl/StoreOperationServiceImpl.java",
            "ai/neargo/shop/food/service/impl/QueueServiceImpl.java");

    @Test
    void onlyIndustrySideServicesLockTheStorePolicyRow() throws IOException {
        Path main = Path.of("src/main/java");
        List<String> users;
        try (Stream<Path> files = Files.walk(main)) {
            users = files.filter(p -> p.toString().endsWith(".java")).filter(p -> {
                try {
                    return Files.readString(p).contains("lockCurrent(");
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            }).map(p -> main.relativize(p).toString()).sorted().toList();
        }
        assertThat(users).containsExactlyInAnyOrderElementsOf(INDUSTRY_SIDE);
    }
}
