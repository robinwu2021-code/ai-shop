package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * 宿主不再有旧美业交易链（ADR-072）：柜台报价下单、确认结账、线下收据、人工受理、服务执行、耗料留存。
 * 美业收款走门店零售单，执行授权在行业库；端口定义与编解码也已删除，
 * 宿主里再长出同名类、旧端点、旧表读写就红。
 */
class LegacyBeautyTradeRetiredTest {

    private static final Path BACKEND = Path.of(System.getProperty("user.dir")).getParent();
    private static final List<String> HOST = List.of("shop-base", "shop-base-auth", "shop-core", "shop-gateway", "shop-app", "shop-inventory");

    private static final Pattern TYPE = Pattern.compile("(?:(?:Internal|Biz|Mp|Remote)?(?:Checkout(?:Service|Payment"
            + "|OrderWriter|Quote|AccessPolicy|Clock|Mappers|Controller)|CounterOrder|CounterEconomic|CounterPurchase"
            + "|CounterQuote|CounterCustomerOwner|ManualServiceAdmission|ManualAdmission|ManualExecution|OfflineReceipt"
            + "|ServiceExecution|ExecutionStock|ExecutionRetention|InventoryExecutionStock|CheckoutPort|CheckoutInternalApi"
            + "|ExecutionReference|ExecutionOriginal|ExecutionEvidence|ExecutionPreparation|ExecutionRemote"
            + "|PlatformExecutionStock|CounterCampaign(?:Rules|Contract))|BeautyStoreOrderPaid)\\w*\\.java");
    private static final Pattern ENDPOINT = Pattern.compile(
            "/biz/service-orders|/offline-receipts|/mp/checkout|/internal/trade/(?:checkout|manual-service-admission|service-execution)");
    private static final Pattern PORT_IMPL = Pattern.compile("implements[^{]*\\b(?:CheckoutPort|ManualServiceAdmissionPort"
            + "|OfflineReceiptPort|ServiceExecution\\w*Port|(?:Inventory)?ExecutionStock\\w*Port)\\b");
    private static final Pattern TABLE = Pattern.compile(
            "\\b(?:ord_checkout_\\w+|ord_service_execution\\w*|ord_manual_service_admission\\w*|prd_execution_retention\\w*)\\b");

    /** 仍可出现旧表名的文件：历史收款记录只读（退款归还库存要用），门店换主体前的历史交易核对只查有没有 */
    private static final Map<String, Set<String>> READ_ONLY = Map.of(
            "OrdManualServiceAdmission.java", Set.of("ord_manual_service_admission"),
            "HistoricalManualReceiptMapper.java", Set.of("ord_manual_service_admission"),
            "StoreRelinkHostFactsPortImpl.java", Set.of("ord_checkout_operation", "ord_checkout_confirmation"));

    @Test
    void hostHasNoRetiredTradeTypes() {
        assertThat(violations((file, text) -> TYPE.matcher(file.getFileName().toString()).matches())).isEmpty();
    }

    @Test
    void hostServesNoRetiredEndpointAndImplementsNoRetiredPort() {
        assertThat(violations((file, text) -> ENDPOINT.matcher(text).find() || PORT_IMPL.matcher(text).find())).isEmpty();
    }

    @Test
    void hostTouchesNoRetiredTable() {
        assertThat(violations((file, text) -> TABLE.matcher(text).results().map(m -> m.group())
                .anyMatch(t -> !READ_ONLY.getOrDefault(file.getFileName().toString(), Set.of()).contains(t)))).isEmpty();
    }

    /** 历史收款记录只读：这个 Mapper 只许查，宿主别处也不许拿它写 */
    @Test
    void historicalReceiptsAreNeverWritten() {
        assertThat(violations((file, text) -> text.contains("HistoricalManualReceiptMapper")
                && Pattern.compile("@(?:Insert|Update|Delete)\\(|manual\\w*\\.(?:insert|update|delete)").matcher(text).find()))
                .isEmpty();
    }

    private static List<String> violations(BiPredicate<Path, String> hit) {
        var found = new ArrayList<String>();
        for (String module : HOST) {
            Path root = BACKEND.resolve(module).resolve("src/main");
            try (Stream<Path> files = Files.walk(root)) {
                files.filter(Files::isRegularFile).filter(f -> !f.toString().contains("/db/"))
                        .filter(f -> f.toString().matches(".*\\.(?:java|xml|yml|properties|tsv|json)"))
                        .filter(f -> hit.test(f, read(f))).forEach(f -> found.add(BACKEND.relativize(f).toString()));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return found;
    }

    private static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
