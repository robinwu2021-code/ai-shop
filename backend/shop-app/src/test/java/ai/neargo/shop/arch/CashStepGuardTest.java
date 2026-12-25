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
 * 一个币种的金额要落在多大的步长上，只有 {@code CashStepPolicy} 知道；算价、收款、退款的代码经 {@code CashSteps} 去问，
 * 不自己写 100、不自己判币种（docs/technical/TDD-试算与报价统一.md §3.1）。
 */
@DisplayName("架构 · 收款步长只在一处定义")
class CashStepGuardTest {
    private static final Path BACKEND = Paths.get(System.getProperty("user.dir")).getParent();
    private static final String CORE = "shop-core/src/main/java/ai/neargo/shop/";

    private static final String COUPON = "shop-base/src/main/java/ai/neargo/shop/common/promotion/CouponCalculation.java";

    /** 行业试算的税、费用、人工改价 */
    private static final String PRICING_KERNEL = "shop-base/src/main/java/ai/neargo/shop/common/pricing/";

    private static final String SHARES = "shop-base/src/main/java/ai/neargo/shop/common/ProportionalShares.java";
    private static final Pattern ALLOCATE = Pattern.compile("\\b(?:LineShares|ProportionalShares)\\.allocate\\(");

    /** 开票把整单优惠摊到课税别：台湾的发票只收整元的明细 */
    private static final String INVOICE_SOURCE =
            "shop-app/src/main/java/ai/neargo/shop/invoicebridge/port/SubOrderInvoiceSourcePortImpl.java";

    /** 算价与摊钱的类：一处都不许有 */
    private static final List<String> PRICING = List.of(
            INVOICE_SOURCE,
            CORE + "trade/service/impl/StoreOrderBenefitPricing.java",
            CORE + "trade/service/impl/CounterQuoteServiceImpl.java",
            CORE + "trade/service/impl/IndustryBenefitOrderServiceImpl.java",
            CORE + "trade/service/impl/PosSaleQuote.java",
            CORE + "trade/service/impl/StoreOrderServiceImpl.java",
            CORE + "trade/order/refund/policy/LineShares.java",
            SHARES,
            CORE + "promotion/port/OrderBenefitPortImpl.java",
            CORE + "promotion/port/CheckoutBenefits.java",
            CORE + "trade/service/impl/OnlineSaleQuote.java",
            CORE + "promotion/service/impl/ActivityPricingServiceImpl.java",
            CORE + "promotion/service/impl/UnifiedOrderActivityPricingServiceImpl.java",
            CORE + "promotion/service/impl/CouponUseServiceImpl.java",
            COUPON,
            PRICING_KERNEL + "PricingFeeEngine.java",
            PRICING_KERNEL + "PricingFeeTaxEngine.java",
            PRICING_KERNEL + "PricingFormula.java",
            PRICING_KERNEL + "FixedPricingFormula.java",
            CORE + "trade/policy/PricingManualPlanCompiler.java",
            CORE + "trade/service/impl/PricingFeeRuleServiceImpl.java");

    /** 写死的进位：对 100 取余、除以 100，或按币种挑 100 */
    private static final Pattern HUNDRED = Pattern.compile("[%/]\\s*100L?\\b|floor(Mod|Div)\\([^;]*\\b100L?\\)|\\?\\s*100L?\\s*:");
    private static final Pattern FIXED_SCALE =
            Pattern.compile("CashStepPolicy\\.(?:step|onStep)\\([^;]*?,\\s*(?:\\d+|[A-Z][A-Z_]*)\\s*\\)");
    private static final Pattern CURRENCY = Pattern.compile("\"(TWD|CNY|JPY|USD)\"");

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
                // 只有两个参数的那个重载不带步长；四个参数的多一个「哪些行是费用」
                assertThat(arguments(code, call.end() - 1)).as(path + " 的分摊没带步长").isBetween(3, 4);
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
        assertThat(found).as("按币种取整请用 CashSteps（见类注释）").isEmpty();
    }

    /** 小数位取市场配置：给 {@code CashStepPolicy} 传写死的位数，等于自己又定了一份步长 */
    @Test
    void nobodyHardcodesTheScale() throws IOException {
        var found = new TreeMap<String, Integer>();
        for (String module : List.of("shop-base", "shop-core", "shop-gateway", "shop-app")) {
            try (Stream<Path> files = Files.walk(BACKEND.resolve(module + "/src/main/java"))) {
                for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                    int hits = (int) FIXED_SCALE.matcher(code(file)).results().count();
                    if (hits > 0) found.put(BACKEND.relativize(file).toString().replace('\\', '/'), hits);
                }
            }
        }
        // 台湾发票的元是税务口径，只用在台币上，不随市场配置变
        assertThat(found).as("按币种取步长请用 CashSteps").isEqualTo(Map.of(PRICING_KERNEL + "TwInvoiceTax.java", 1));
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
