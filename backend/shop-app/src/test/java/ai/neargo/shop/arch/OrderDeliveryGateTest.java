package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 付清后按商品种类交接的约束（TDD-付清后按商品种类交接 §5.3）。 */
class OrderDeliveryGateTest {

    private static final Path BACKEND = Path.of(System.getProperty("user.dir")).getParent();
    private static final Path TRADE = BACKEND.resolve("shop-core/src/main/java/ai/neargo/shop/trade");
    private static final Path DELIVERY = TRADE.resolve("delivery");
    private static final Pattern KIND_LITERAL = Pattern.compile("\"(CARD|SERVICE|VIRTUAL|NORMAL|FRESH)\"");
    /** 同样的字面量在这些类里是付款手段（刷卡）、订单类型或履约类型，不是商品种类 */
    private static final Set<String> OTHER_MEANING = Set.of("StoreOrderValues.java", "OfflineReceiptCodes.java",
            "StoreOrderRefundService.java", "StoreOrderRefundServiceImpl.java", "StoreOrderSettlementServiceImpl.java",
            "IndustryFulfillmentCodes.java", "IndustryTerminalRefundPortImpl.java", "CashShiftServiceImpl.java");

    @Test
    @DisplayName("★★ 交易域不写商品种类的字面量，一律用 GoodsTypes")
    void goodsKindsAreNeverWrittenAsLiterals() {
        List<String> hits = new ArrayList<>();
        for (Path file : sources(TRADE)) {
            if (OTHER_MEANING.contains(file.getFileName().toString())) {
                continue;
            }
            for (String line : code(file)) {
                // 售卖模式（普通 / 仅活动）也有 NORMAL，不是商品种类
                if (KIND_LITERAL.matcher(line).find() && !line.contains("saleMode")) {
                    hits.add(file.getFileName() + "：" + line.strip());
                }
            }
        }
        assertThat(hits).as("改用 ai.neargo.shop.spi.product.GoodsTypes").isEmpty();
    }

    @Test
    @DisplayName("★★ 交付登记里不写业态，也不碰营销的发放：卡付清后就是营销的事")
    void deliveryKnowsNeitherIndustriesNorEntitlements() {
        List<Path> files = sources(DELIVERY);
        assertThat(files).as("包挪走了的话，这条规则对空集恒绿").isNotEmpty();
        for (Path file : files) {
            assertThat(String.join("\n", code(file))).as(file.getFileName().toString())
                    .doesNotContain("FOOD", "BEAUTY", "ai.neargo.shop.promotion", "ai.neargo.shop.spi.marketing",
                            "ai.neargo.shop.trade.entitlement");
        }
    }

    @Test
    @DisplayName("★★ 待交付单元由 OrderLineDelivery 登记和作废、SoldServicePortImpl 记行业做到哪一步，"
            + "行业单的交付进度归 IndustryLineProgress；主干挂接（正式环境不装配）那两处是仅有的例外")
    void unitsAreWrittenInOnePlace() {
        assertThat(sources(BACKEND.resolve("shop-core/src/main/java")).stream()
                .filter(f -> String.join("\n", code(f)).contains("FulfillmentUnitMapper"))
                .map(f -> f.getFileName().toString()))
                .containsExactlyInAnyOrder("OrderLineDelivery.java", "IndustryLineProgress.java",
                        "SoldServicePortImpl.java",
                        "OrderPlacementPortImpl.java", "PaymentPortImpl.java");
    }

    @Test
    @DisplayName("★★ 让订单付清或接单的每一处都登记待交付")
    void everyPaidOrAcceptedPathRegistersDelivery() {
        var paid = Pattern.compile("OrderEvent\\.(PAY_CONFIRMED|PAID|ACCEPT_UNPAID)\\b"
                + "|setStatus\\(OrdSubOrder\\.WAIT_FULFILL\\)");
        // 状态机自己的定义不算；到店服务单由行业库记交付；PaymentPortImpl 是主干挂接，建单时就建了单元；
        // StoreOrderClosingServiceImpl 只读流水，查已经发生的付清
        var exempt = Set.of("OrderTransitions.java", "OrderStateMachine.java", "OrderEvent.java",
                "IndustryOrderServiceImpl.java", "PaymentPortImpl.java", "StoreOrderClosingServiceImpl.java");
        var paths = sources(TRADE).stream().filter(f -> !exempt.contains(f.getFileName().toString()))
                .filter(f -> paid.matcher(String.join("\n", code(f))).find()).toList();
        assertThat(paths.stream().map(f -> f.getFileName().toString())).containsExactlyInAnyOrder("OrderServiceImpl.java",
                "StoreOrderSettlementServiceImpl.java", "IndustryChannelOrderCommitter.java");
        assertThat(paths).allSatisfy(f -> assertThat(String.join("\n", code(f))).as(f.getFileName().toString())
                .contains("deliveries.sync(sub);"));
    }

    private static List<Path> sources(Path root) {
        try (Stream<Path> files = Files.walk(root)) {
            return files.filter(p -> p.toString().endsWith(".java")).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 去掉注释行 */
    private static List<String> code(Path file) {
        try {
            return Files.readAllLines(file, StandardCharsets.UTF_8).stream()
                    .filter(l -> !l.strip().startsWith("*") && !l.strip().startsWith("/*") && !l.strip().startsWith("//"))
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
