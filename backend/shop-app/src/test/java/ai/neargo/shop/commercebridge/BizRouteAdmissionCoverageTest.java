package ai.neargo.shop.commercebridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 每个 {@code /biz/} 端点对新模型门店开不开，都要有人说过一句。
 *
 * <p>准入表是手工维护的，没登记就默认拒绝，而旧模型门店不受它约束：漏登记时老店照常、只有新店 403，
 * 开发时看不出来（零售核心链路验证 D2）。{@link PocketRoutesAdmissionTest} 只看得到 Pocket 已经在调、
 * 而且清单重新生成过的那些；这里直接对着控制器查。
 */
class BizRouteAdmissionCoverageTest {
    private static final Path CLOSED = Path.of("../known-biz-admission-closed.txt");

    /** 登记过的「不开放」：{@code 方法 路径}。 */
    private static Set<String> closed() throws IOException {
        List<String[]> rows = Files.readAllLines(CLOSED).stream().filter(l -> !l.isBlank() && !l.startsWith("#"))
                .map(l -> l.split("\t")).toList();
        assertThat(rows).as("每行三列：方法、路径、原因").allMatch(c -> c.length == 3 && !c[2].isBlank());
        return rows.stream().map(c -> c[0] + " " + c[1]).collect(Collectors.toCollection(TreeSet::new));
    }

    private static Set<String> denied() {
        return RetailMethodPairsTest.handlers("ai/neargo/**/*Controller").stream()
                .filter(h -> h.pattern().startsWith("/biz/"))
                .filter(h -> StoreAdmissionRoutes.describe(h.verb(), h.pattern()).startsWith("DENY"))
                .map(h -> h.verb() + " " + h.pattern()).collect(Collectors.toCollection(TreeSet::new));
    }

    @Test
    @DisplayName("★★★ 新加的 /biz/ 端点要么登记进门店准入表，要么写明为什么不开放")
    void everyBizEndpointIsEitherAdmittedOrDeliberatelyClosed() throws IOException {
        Set<String> missing = new TreeSet<>(denied());
        missing.removeAll(closed());
        assertThat(missing).as("新门店访问会 403：登记进 ShopStoreMemberRoutes，或写进 " + CLOSED.getFileName()).isEmpty();
    }

    @Test
    @DisplayName("★★ 「不开放」的清单里没有已经登记或已经删掉的端点")
    void closedListHasNoStaleRows() throws IOException {
        Set<String> stale = new TreeSet<>(closed());
        stale.removeAll(denied());
        assertThat(stale).isEmpty();
    }
}
