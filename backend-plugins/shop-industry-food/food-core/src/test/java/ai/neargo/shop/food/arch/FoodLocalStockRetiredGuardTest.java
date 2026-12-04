package ai.neargo.shop.food.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * TDD-餐饮自带库存账退役：餐饮自带的第二套库存账按步删除，库存一律走独立库存服务。
 * 名单只减不增：每删一块就从这里删掉对应的 Mapper，清空即退役完成。
 */
class FoodLocalStockRetiredGuardTest {
    private static final Set<String> REMAINING = Set.of(
            "StockItemMapper", "StockBalanceMapper", "StockReservationMapper", "StockReservationItemMapper",
            "StockCommandMapper", "StockMovementMapper",
            "StockSyncConfigMapper", "StockSyncMappingMapper", "StockSyncDeliveryMapper", "StockSyncItemStateMapper",
            "StockSyncDifferenceMapper", "StockSyncReconciliationMapper",
            "ProductionConsumptionMapper", "ProductionConsumptionLineMapper", "ReturnStockDispositionMapper");

    private static final Pattern MAPPER_DECL = Pattern.compile("interface\\s+(\\w+Mapper)\\s+extends");

    @Test
    void localStockMappersOnlyShrink() throws IOException {
        Path foodMappers = Path.of("src/main/java/ai/neargo/shop/food/mapper/FoodMappers.java");
        Set<String> declared = new TreeSet<>();
        Matcher m = MAPPER_DECL.matcher(Files.readString(foodMappers));
        while (m.find()) {
            if (REMAINING.contains(m.group(1))) {
                declared.add(m.group(1));
            }
        }
        assertThat(declared).containsExactlyInAnyOrderElementsOf(REMAINING);
    }
}
