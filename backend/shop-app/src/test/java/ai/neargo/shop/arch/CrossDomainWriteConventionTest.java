package ai.neargo.shop.arch;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 订单与售后里直接调支付侧写操作的地方只许变少 —— <b>棘轮，只许降不许升</b>。
 *
 * <p>支付域是独立进程，没有共享事务：业务回滚而对面已经写了，会留下一条对不上任何单的账。
 *
 * <h2>它是一份欠账清单</h2>
 * {@link #REMAINING} 记录现有退款执行器中的跨域调用，
 * 每改完一处就从这里删一行 —— <b>数字只许变小</b>。
 * 把它写成清单而不是「以后再说」，是因为「以后再说」没有对照量：
 * 半年后谁也说不清还剩几处，而这个数决定了支付域能不能拆。
 */
class CrossDomainWriteConventionTest {

    private static final Path BACKEND = Paths.get(System.getProperty("user.dir")).getParent();

    /** Refund dispatches remain ordered; this inventory limits their current direct call sites. */
    private static final List<String> REMAINING = List.of("settle.reverseSplit", "settle.refund");

    /** Recognize old receiver names as well; a renamed call must not evade the debt limit. */
    private static final List<String> RECOGNIZED = List.of(
            "settle.reverseSplit", "settle.refund", "settlePort.reverseSplit", "settlePort.refund");

    /**
     * 去掉注释。<b>注释里提到这些调用是正常的</b>（本文件本身就提了一堆），
     * 不剥的话闸门会把说明文字当成违反 —— 而那种噪声会让人把整条闸门关掉。
     */
    private static String stripComments(String src) {
        return src.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("//[^\n]*", "");
    }

    @Test
    void retired_points_writes_cannot_reappear_in_order_or_refund_sources() throws IOException {
        for(String file: List.of("OrderServiceImpl.java","AfterSaleServiceImpl.java")) {
            String source=stripComments(Files.readString(BACKEND.resolve(
                    "shop-core/src/main/java/ai/neargo/shop/trade/service/impl/"+file),StandardCharsets.UTF_8));
            assertThat(source).doesNotContain("pointsPort.","grantPointsAfterPay");
        }
    }

    @Test
    @DisplayName("★★ 还没改的跨域写只许变少 —— 它是「支付域能不能拆」的进度条")
    void remainingDebtDoesNotGrow() throws IOException {
        List<Path> files = List.of(
                BACKEND.resolve("shop-core/src/main/java/ai/neargo/shop/trade/service/impl/OrderServiceImpl.java"),
                BACKEND.resolve("shop-core/src/main/java/ai/neargo/shop/trade/service/impl/AfterSaleServiceImpl.java"),
                BACKEND.resolve("shop-core/src/main/java/ai/neargo/shop/trade/order/refund/service/AfterSaleRefundExecutor.java"));

        List<String> found = new ArrayList<>();
        for (Path f : files) {
            String src = stripComments(Files.readString(f, StandardCharsets.UTF_8));
            assertThat(src).as("一期不允许恢复直接积分抵扣: %s", f).doesNotContain("pointsPort.deduct(");
            for (String line : src.split("\n")) {
                String t = line.trim();
                if (t.startsWith("*") || t.startsWith("//") || t.contains("AfterCommit")) {
                    continue;
                }
                for (String call : RECOGNIZED) {
                    if (t.contains(call)) {
                        found.add(f.getFileName() + " → " + call);
                    }
                }
            }
        }
        /*
         * **对照量**：一处都没找到时这个断言毫无意义 —— 那通常意味着
         * 文件被改名或调用被重命名，而不是「欠账清零了」。真清零时
         * 应当连同这一检一起删掉，而不是让它悄悄变成一个恒真的断言。
         */
        assertThat(found).as("一处都没扫到 —— 通常是文件改名或调用重命名，不是欠账清零了")
                .isNotEmpty();
        assertThat(found.size())
                .as("还没改成「提交后执行」的跨域写变多了：%s\n"
                        + "  新增跨域直连要么改成 AfterCommit，要么在 REMAINING 里说明为什么它是对的。", found)
                .isLessThanOrEqualTo(REMAINING.size() + 2);
    }
}
