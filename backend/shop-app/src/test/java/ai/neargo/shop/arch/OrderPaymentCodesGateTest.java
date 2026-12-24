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
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 收款记录 {@code ord_payment} 的状态、来源、用途、退款方式、异常原因只在 {@code OrderPaymentCodes} 里定义
 * （TDD-收款事实与异常收款统一 §1.5、§3.5）：同一个词散在几十处 SQL 里，改一个取值就会漏。
 *
 * <p>别的表、别的接口也用同样的词，逐处列在例外里；新增例外前先确认那不是 {@code ord_payment} 的取值。
 */
@DisplayName("架构 · 收款记录的取值只用常量")
class OrderPaymentCodesGateTest {

    private static final Path BACKEND = Path.of(System.getProperty("user.dir")).getParent();
    private static final String WORDS = "CONFIRMED|CANCELLED|REVERSED|STORE_COLLECT|ONLINE|OFFLINE|PAY|DEPOSIT|REFUND"
            + "|VOID|RETURN|LATE|DUPLICATE|AMOUNT_MISMATCH";
    private static final Pattern IN_SQL = Pattern.compile("'(" + WORDS + ")'");
    /** 线下记账对外的取值，表里没有；与表里取值的互换只在 OfflineReceiptCodes 里做一次 */
    private static final Pattern SHOWN_IN_SQL = Pattern.compile("'(RECORDED|VOIDED|BANK_TRANSFER|EXTERNAL_POS)'");
    private static final Pattern IN_JAVA = Pattern.compile("\"(" + WORDS + ")\"");
    private static final Pattern TABLE = Pattern.compile("\\bord_payment\\b");
    private static final Pattern RECEIPT_CODE = Pattern.compile(
            "\\b(OfflinePaymentMapper|OrdPayment|StoreOrderSettlementService)\\b");
    /** 注释换成空格；字符串原样留下，免得把 SQL 里的内容当注释 */
    private static final Pattern TOKEN = Pattern.compile(
            "/\\*.*?\\*/|//[^\\n]*|\"\"\".*?\"\"\"|\"(?:\\\\.|[^\"\\\\\\n])*\"", Pattern.DOTALL);

    /** SQL 里不是 ord_payment 取值的写法 */
    private static final Map<String, List<String>> OTHER_SQL = Map.of(
            // 汇总里给人看的付款方式
            "MoneySummaryMapper.java", List.of("THEN 'ONLINE'", "'ONLINE' AS method"),
            // 订单的付款状态
            "OrderPageQueryServiceImpl.java", List.of("pay_state IN ('UNPAID','CANCELLED')"));

    /** Java 里不是 ord_payment 取值的词 */
    private static final Map<String, Set<String>> OTHER_JAVA = Map.of(
            // 订单详情给端上看的收款渠道
            "MerchantOrderServiceImpl.java", Set.of("ONLINE", "OFFLINE"),
            "StoreSaleDetail.java", Set.of("ONLINE", "OFFLINE"),
            // 活动名额的分配结果
            "StoreOrderServiceImpl.java", Set.of("CANCELLED"),
            // 分单方案自己的状态
            "StoreOrderSplitServiceImpl.java", Set.of("CONFIRMED", "CANCELLED"),
            // 终端收款尝试的失败码
            "StoreTerminalPaymentServiceImpl.java", Set.of("AMOUNT_MISMATCH"),
            // 支付事件的应答
            "OrderPaymentResultServiceImpl.java", Set.of("DUPLICATE"),
            // near-pay 多收付款通知的原因，不是 ord_payment 的取值
            "OrdPaymentExceptionNotice.java", Set.of("DUPLICATE", "LATE"),
            "PaymentCollectionServiceImpl.java", Set.of("DUPLICATE"));

    @Test
    void sqlOnOrdPaymentUsesConstants() throws IOException {
        List<String> hits = new ArrayList<>();
        for (Path p : mainSources()) {
            String code = withoutComments(p);
            if (!TABLE.matcher(code).find()) continue;
            for (String other : OTHER_SQL.getOrDefault(name(p), List.of())) code = code.replace(other, "");
            IN_SQL.matcher(code).results().map(MatchResult::group).distinct().forEach(w -> hits.add(name(p) + " " + w));
        }
        assertThat(hits).as("读写 ord_payment 的 SQL 里写了取值字面量，改用 OrderPaymentCodes.Sql").isEmpty();
    }

    @Test
    void sqlDoesNotTranslateShownValues() throws IOException {
        List<String> hits = new ArrayList<>();
        for (Path p : mainSources()) {
            String code = withoutComments(p);
            if (TABLE.matcher(code).find() && SHOWN_IN_SQL.matcher(code).find()) hits.add(name(p));
        }
        assertThat(hits).as("SQL 里又翻译了线下记账的对外取值，改用 OfflineReceiptCodes").isEmpty();
    }

    @Test
    void receiptServicesUseConstants() throws IOException {
        List<String> hits = new ArrayList<>();
        for (Path p : mainSources()) {
            String code = withoutComments(p);
            if (!RECEIPT_CODE.matcher(code).find()) continue;
            Set<String> other = OTHER_JAVA.getOrDefault(name(p), Set.of());
            IN_JAVA.matcher(code).results().map(m -> m.group(1)).distinct().filter(w -> !other.contains(w))
                    .forEach(w -> hits.add(name(p) + " " + w));
        }
        assertThat(hits).as("收款记录的取值写成了字面量，改用 OrderPaymentCodes").isEmpty();
    }

    private static List<Path> mainSources() throws IOException {
        try (Stream<Path> files = Files.walk(BACKEND)) {
            return files.filter(p -> p.toString().contains("/src/main/java/") && p.toString().endsWith(".java"))
                    .filter(p -> !name(p).equals("OrderPaymentCodes.java")).sorted().toList();
        }
    }

    private static String name(Path p) {
        return p.getFileName().toString();
    }

    private static String withoutComments(Path p) {
        try {
            return TOKEN.matcher(Files.readString(p, StandardCharsets.UTF_8))
                    .replaceAll(m -> m.group().startsWith("/") ? " " : Matcher.quoteReplacement(m.group()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
