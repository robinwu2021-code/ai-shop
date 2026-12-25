package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 四条建单路径都登记停售与限量（TDD-限量与临时停售 §2.4）。少接一条，那条路就能绕过去，而且不报错。
 *
 * <p>线上与行业两条手工装配不起来，所以按源码核：登记在写单的方法里，且在锁库存或提交之前。
 */
class SaleRestrictionCallSiteTest {

    private static final Path IMPL = Path.of("src/main/java/ai/neargo/shop/trade/service/impl");

    @Test
    @DisplayName("★★ 线上：建单事务里、锁库存之前，不拦的那种不许用")
    void online() throws IOException {
        String body = method("OrderServiceImpl", "private OrderVO doCreate(");
        assertThat(body).containsOnlyOnce("saleRestrictions.sell(SaleRestrictionPort.Sale.enforced(");
        assertThat(body.indexOf("saleRestrictions.sell(")).isBetween(body.indexOf("creationRecovery.enlist("),
                body.indexOf("stockAllocator.reserve("));
    }

    @Test
    @DisplayName("★★ 柜台、挂单、离线、行业结帐：登记在锁库存之前")
    void counter() throws IOException {
        String body = method("StoreOrderServiceImpl", "private String insert(");
        assertThat(body).containsOnlyOnce("registerSale(");
        assertThat(body.indexOf("registerSale(")).isLessThan(body.indexOf("lockStock("));
    }

    @Test
    @DisplayName("★★ 行业按来源建单：写单的事务里拦")
    void industrySource() throws IOException {
        assertThat(method("IndustryOrderServiceImpl", "private Result persist("))
                .containsOnlyOnce("SaleRestrictionPort.Sale.enforced(");
    }

    @Test
    @DisplayName("★★ 渠道：第一次准备时查，接单时只计数")
    void channel() throws IOException {
        assertThat(method("IndustryChannelOrderServiceImpl", "public Preparation prepare("))
                .containsOnlyOnce("saleRestrictions.requireSellable(").contains("original == null && saleRestrictions != null");
        assertThat(method("IndustryChannelOrderCommitter", "Acceptance commit("))
                .containsOnlyOnce("SaleRestrictionPort.Sale.counted(").doesNotContain("Sale.enforced(");
    }

    @Test
    @DisplayName("★★ 柜台试算：问建单时那一处，只读，算优惠和存报价之前")
    void counterQuote() throws IOException {
        String body = method("CounterQuoteServiceImpl", "public QuoteView create(");
        assertThat(body).containsOnlyOnce("saleRestrictions.requireSellable(").doesNotContain("saleRestrictions.sell(");
        assertThat(body.indexOf("saleRestrictions.requireSellable(")).isLessThan(body.indexOf("pricing.counter("));
    }

    @Test
    @DisplayName("★★ 停售、限量不够这两个错误只由 SaleRestrictionBook 给：别处自己判一遍，试算与建单的说法就会对不上")
    void onlyTheBookRefuses() throws IOException {
        try (var files = Files.walk(Path.of("src/main/java"))) {
            assertThat(files.filter(p -> p.toString().endsWith(".java")).filter(p -> {
                try {
                    return Pattern.compile("(?<!#)GOODS_SALE_(PAUSED|LIMIT_SHORT)").matcher(Files.readString(p)
                            .replaceAll("(?s)/\\*.*?\\*/", "")).find();
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            }).map(p -> p.getFileName().toString())).containsExactly("SaleRestrictionBook.java");
        }
    }

    /** 从签名到同一缩进的收尾括号 */
    private static String method(String type, String signature) throws IOException {
        String source = Files.readString(IMPL.resolve(type + ".java"));
        int from = source.indexOf("    " + signature);
        assertThat(from).as(type + " 里没有 " + signature).isNotNegative();
        var end = Pattern.compile("\\n    }\\n").matcher(source);
        assertThat(end.find(from)).isTrue();
        return source.substring(from, end.end());
    }
}
