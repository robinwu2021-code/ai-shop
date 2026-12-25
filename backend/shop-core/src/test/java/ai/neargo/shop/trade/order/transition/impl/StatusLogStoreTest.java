package ai.neargo.shop.trade.order.transition.impl;

import ai.neargo.shop.spi.trade.OrderLogAction;
import ai.neargo.shop.trade.entity.OrdStatusLog;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 操作纪录的代号（TDD-线上单当面收款与备注取消 §2.10，AC12–AC16） */
class StatusLogStoreTest {

    private static final Path DOC = Path.of("../../docs/technical/TDD-线上单当面收款与备注取消.md");

    private static OrdStatusLog row(ai.neargo.shop.spi.trade.StatusNote note) {
        return StatusLogStore.row("SO1", "CANCELLED", note, OrdStatusLog.BY_MERCHANT, "U1");
    }

    @Test
    void aRowCarriesTheOriginalTextTheCodeAndTheParameters() {
        var row = row(OrderLogAction.ORDER_CANCELLED_BY_MERCHANT.note("卖\"完\"了 $1"));
        assertThat(row.getLabel()).isEqualTo("商家取消：卖\"完\"了 $1");
        assertThat(row.getActionCode()).isEqualTo("ORDER_CANCELLED_BY_MERCHANT");
        assertThat(StatusLogStore.params(row.getActionParams())).containsExactly(java.util.Map.entry("reason", "卖\"完\"了 $1"));
        assertThat(row.getTenantNo()).isEqualTo("MAIN");
        assertThat(row.getAt()).isNotNull();
    }

    @Test
    void parametersThatHaveNoValueAreLeftOutAndOldRowsReadAsEmpty() {
        var buyer = row(OrderLogAction.ORDER_CANCELLED_BY_BUYER.note((Object) null));
        assertThat(buyer.getLabel()).isEqualTo("订单已取消");
        assertThat(buyer.getActionParams()).isNull();
        assertThat(StatusLogStore.params(buyer.getActionParams())).isEmpty();
        // 原因缺着的时候原文一直是这个样子，不顺手改
        assertThat(OrderLogAction.ORDER_CANCELLED_BY_PLATFORM.note((Object) null).label()).isEqualTo("平台代客取消：null");
        assertThat(StatusLogStore.params(new OrdStatusLog().getActionParams())).isEmpty();
    }

    /** 列只有 64 宽：文字截断，参数留全文 */
    @Test
    void aLongTextIsCutButTheParametersAreNot() {
        String reason = "写错了".repeat(30);
        var note = OrderLogAction.WAYBILL_CORRECTED.note("SF1", reason).cut(StatusLogStore.LABEL_WIDTH);
        assertThat(note.label()).hasSize(StatusLogStore.LABEL_WIDTH).startsWith("更正运单（原 SF1）写错了");
        assertThat(note.params()).containsEntry("reason", reason).containsEntry("oldWaybillNo", "SF1");
    }

    @Test
    void aNoteNeedsExactlyTheDeclaredParameters() {
        assertThatThrownBy(() -> OrderLogAction.SHIPPED.note()).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OrderLogAction.VERIFIED.note("x")).isInstanceOf(IllegalArgumentException.class);
    }

    /** 列宽 40；端上按代号翻译，TDD 里的表漏一个，那一句就翻不出来 */
    @Test
    void theCodeTableInTheDesignDocumentMatchesTheCode() throws IOException {
        var rows = Pattern.compile("^\\| `([A-Z][A-Z0-9_]+)` \\| (.*?) \\| (.*?) \\|$", Pattern.MULTILINE)
                .matcher(Files.readString(DOC)).results()
                .map(m -> m.group(1) + "|" + m.group(2) + "|" + m.group(3)).toList();
        assertThat(rows).containsExactlyElementsOf(Arrays.stream(OrderLogAction.values())
                .map(a -> a.name() + "|" + (a.template() == null ? "（不写文字）" : a.template()) + "|"
                        + (a.params().isEmpty() ? "—" : String.join("、", a.params()))).toList());
        assertThat(OrderLogAction.values()).allSatisfy(a -> assertThat(a.name().length()).isLessThanOrEqualTo(40));
    }

    /** 写入点只有一处造行：绕开它就没有代号，端上那一句翻不出来 */
    @Test
    void nothingElseInTheMainCodeMakesOrInsertsARow() throws IOException {
        var forbidden = Pattern.compile("new\\s+OrdStatusLog\\s*\\(|(?i:insert\\s+(ignore\\s+)?into\\s+`?ord_status_log)");
        List<String> offenders = new ArrayList<>();
        int scanned = 0;
        for (Path file : mainSources()) {
            scanned++;
            if (!file.endsWith("StatusLogStore.java") && forbidden.matcher(Files.readString(file)).find()) {
                offenders.add(file.toString());
            }
        }
        assertThat(scanned).as("真的扫到了源码").isGreaterThan(1000);
        assertThat(offenders).as("操作纪录一律经 StatusLogStore.row").isEmpty();
    }

    private static List<Path> mainSources() throws IOException {
        try (Stream<Path> all = Files.walk(Path.of(".."))) {
            return all.filter(p -> p.toString().contains("/src/main/")
                    && (p.toString().endsWith(".java") || p.toString().endsWith(".xml"))).toList();
        }
    }
}
