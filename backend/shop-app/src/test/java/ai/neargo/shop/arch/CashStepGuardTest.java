package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 一个币种的金额要落在多大的步长上，只有 {@code CashStepPolicy} 知道；算价的代码经 {@code CashSteps} 去问，
 * 不自己写 100、不自己判币种（docs/technical/TDD-试算与报价统一.md §3.1）。
 */
@DisplayName("架构 · 收款步长只在一处定义")
class CashStepGuardTest {
    private static final Path BACKEND = Paths.get(System.getProperty("user.dir")).getParent();
    private static final String CORE = "shop-core/src/main/java/ai/neargo/shop/";
    private static final String GATEWAY = "shop-gateway/src/main/java/ai/neargo/shop/";

    private static final String COUPON = "shop-base/src/main/java/ai/neargo/shop/common/promotion/CouponCalculation.java";

    private static final String SHARES = "shop-base/src/main/java/ai/neargo/shop/common/ProportionalShares.java";
    private static final Pattern ALLOCATE = Pattern.compile("\\b(?:LineShares|ProportionalShares)\\.allocate\\(");

    /** 算价的类：一处都不许有 */
    private static final List<String> PRICING = List.of(
            CORE + "trade/service/impl/StoreOrderBenefitPricing.java",
            CORE + "trade/service/impl/CounterQuoteServiceImpl.java",
            CORE + "trade/service/impl/IndustryBenefitOrderServiceImpl.java",
            CORE + "trade/service/impl/PosSaleQuote.java",
            CORE + "trade/service/impl/StoreOrderServiceImpl.java",
            CORE + "trade/order/refund/policy/LineShares.java",
            SHARES,
            CORE + "promotion/port/OrderBenefitPortImpl.java",
            CORE + "promotion/service/impl/ActivityPricingServiceImpl.java",
            CORE + "promotion/service/impl/UnifiedOrderActivityPricingServiceImpl.java",
            CORE + "promotion/service/impl/CouponUseServiceImpl.java",
            COUPON);

    /** 写死的进位：对 100 取余、除以 100，或按币种挑 100 */
    private static final Pattern HUNDRED = Pattern.compile("[%/]\\s*100L?\\b|floor(Mod|Div)\\([^;]*\\b100L?\\)|\\?\\s*100L?\\s*:");
    private static final Pattern CURRENCY = Pattern.compile("\"(TWD|CNY|JPY|USD)\"");
    /** 收款、退款那几处在统一之前就各写了一份，只减不增：改掉一处就从这里删一行 */
    private static final Map<String, Integer> OWED = Map.of(
            CORE + "trade/order/refund/service/BasicRefundPolicy.java", 1,
            CORE + "trade/service/impl/ServiceLineRefunds.java", 1,
            CORE + "trade/service/impl/StoreTerminalRefundServiceImpl.java", 1,
            CORE + "trade/service/impl/StoreTerminalPaymentServiceImpl.java", 1,
            GATEWAY + "paybridge/StoreOrderCollectionService.java", 2,
            GATEWAY + "payclient/port/AcquiringStoreTerminalPaymentPort.java", 1,
            GATEWAY + "payclient/port/AcquiringPaymentInitiationPort.java", 1);

    @Test
    void pricingAsksForTheStep() throws IOException {
        for (String path : PRICING) {
            String code = code(BACKEND.resolve(path));
            assertThat(CURRENCY.matcher(code).results().map(r -> r.group()).toList()).as(path + " 自己判了币种").isEmpty();
            assertThat(HUNDRED.matcher(code).results().map(r -> r.group()).toList()).as(path + " 自己写了 100").isEmpty();
        }
    }

    /** 摊到行不带步长就会摊出零头 */
    @Test
    void sharesInPricingCarryTheStep() throws IOException {
        int calls = 0;
        for (String path : PRICING) {
            if (path.endsWith("LineShares.java")) continue;
            String code = code(BACKEND.resolve(path));
            for (var call : ALLOCATE.matcher(code).results().toList()) {
                calls++;
                assertThat(arguments(code, call.end() - 1)).as(path + " 的分摊没带步长").isEqualTo(3);
            }
        }
        assertThat(calls).as("一处分摊都没扫到，类搬走了就跟着改").isPositive();
    }

    @Test
    void nobodyElseWritesTheirOwnStep() throws IOException {
        var found = new TreeMap<String, Integer>();
        for (String module : List.of("shop-base", "shop-core", "shop-gateway", "shop-app")) {
            try (Stream<Path> files = Files.walk(BACKEND.resolve(module + "/src/main/java"))) {
                for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                    int hits = (int) code(file).lines()
                            .filter(l -> CURRENCY.matcher(l).find() && HUNDRED.matcher(l).find()).count();
                    if (hits > 0) found.put(BACKEND.relativize(file).toString().replace('\\', '/'), hits);
                }
            }
        }
        assertThat(found).as("按币种取整请用 CashSteps（见类注释）").isEqualTo(new TreeMap<>(OWED));
    }

    /** 去掉注释：注释里提到币种不算 */
    private static String code(Path file) throws IOException {
        return Files.readString(file).replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//.*$", "");
    }

    private static int arguments(String code, int open) {
        int depth = 0;
        int count = 1;
        for (int i = open; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c == '(' || c == '{' || c == '[') depth++;
            else if (c == ')' || c == '}' || c == ']') {
                if (--depth == 0) return count;
            } else if (c == ',' && depth == 1) count++;
        }
        throw new IllegalStateException("括号不配对");
    }
}
