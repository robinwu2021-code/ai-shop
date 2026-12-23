package ai.neargo.shop.trade.order.aftersale;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * 售后退款成功只在一处收尾（TDD-售后退款走统一退款单 §2.4）。
 *
 * <p>要在「退款成功」时多做一件事的（例如收回还没交付的份数），接到那一处就够；再冒出第二处，新加的事就会漏掉一条路。
 */
class AfterSaleRefundSingleCompletionTest {
    private static final Pattern COMPLETES = Pattern.compile(
            "new\\s+(OrderEvents\\.)?AfterSaleRefunded\\(|AfterSaleEvent\\.(REFUND_SUCCEEDED|BENEFITS_SETTLED)\\b");

    @Test
    void onlyOneClassCompletesAnAfterSaleRefund() throws IOException {
        Path trade = Path.of("src/main/java/ai/neargo/shop/trade");
        try (var files = Files.walk(trade)) {
            var found = files.filter(p -> p.toString().endsWith(".java"))
                    .filter(p -> COMPLETES.matcher(read(p)).find())
                    .map(p -> p.getFileName().toString()).sorted().toList();
            assertEquals(List.of("AfterSaleRefundCompletion.java"), found);
        }
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
