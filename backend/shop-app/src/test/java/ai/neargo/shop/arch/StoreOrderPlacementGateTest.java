package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 建门店订单的地方只减不增，门店销售单只有一条路（TDD-建单收成一处）。落库经不经写入点由 {@link StoreOrderWriteGateTest} 管。 */
class StoreOrderPlacementGateTest {

    private static final Path BACKEND = Path.of(System.getProperty("user.dir")).getParent();
    private static final Path PLUGINS = BACKEND.resolveSibling("backend-plugins");
    private static final String SALE = "StoreOrderServiceImpl.java";
    /** 现有的四套，收一套删一个；新的来源走已有的建单，不往这里加 */
    private static final List<String> CREATORS = List.of("IndustryChannelOrderCommitter.java",
            "IndustryOrderServiceImpl.java", "OrderServiceImpl.java", SALE);

    @Test
    @DisplayName("★★ 写门店订单的只有登记过的几套，不许再长出一套")
    void noNewWayToCreateAStoreOrder() throws IOException {
        try (Stream<Path> a = Files.walk(BACKEND); Stream<Path> b = Files.walk(PLUGINS)) {
            List<String> creators = Stream.concat(a, b)
                    .filter(p -> p.toString().contains("/src/main/java/") && p.toString().endsWith(".java"))
                    .filter(p -> count(code(p), "StoreOrderWriter.insert(") > 0)
                    .map(p -> p.getFileName().toString()).sorted().toList();
            assertThat(creators).as("收掉一套就从名单里删；多出来的改走已有的建单").isEqualTo(CREATORS);
        }
    }

    @Test
    @DisplayName("★★ 门店销售单：查门店、锁归属、写单，都只写在 placeSale 一处；取号只在写单里一处")
    void aStoreSaleIsPlacedInOnePlace() throws IOException {
        Path file;
        try (Stream<Path> files = Files.walk(BACKEND.resolve("shop-core/src/main/java"))) {
            file = files.filter(p -> p.endsWith(SALE)).findFirst().orElseThrow();
        }
        String all = code(file);
        int from = all.indexOf("private <T> T placeSale(");
        String placeSale = all.substring(from, all.indexOf("\n    }\n", from));
        // 号不再预留（ADR-074，36da5ec60d）：写单时在事务里直接取，全文件只取一次
        assertThat(count(all, "numbers.next(BizNumber.SUB_ORDER)")).as("取门店订单号").isEqualTo(1);
        for (String step : List.of("StoreAvailability::requireAcceptingOrders",
                "ownership.withStoreLock(", " insert(scope, cmd,", " plan(scope, cmd)", "StoreOrderWriter.insert(")) {
            assertThat(count(all, step)).as(step).isEqualTo(1);
            if (!step.startsWith("StoreOrderWriter")) assertThat(placeSale).contains(step);
        }
    }

    private static int count(String text, String part) {
        return text.split(java.util.regex.Pattern.quote(part), -1).length - 1;
    }

    /** 去掉注释的源码 */
    private static String code(Path p) {
        try {
            return Files.readString(p).replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//.*$", "");
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
