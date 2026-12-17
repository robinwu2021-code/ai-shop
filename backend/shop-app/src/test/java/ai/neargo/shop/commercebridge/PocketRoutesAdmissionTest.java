package ai.neargo.shop.commercebridge;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Pocket 调用的每一条 ai-shop /biz 路由，都必须在门店准入表里有归属，不能落到 DENY。
 *
 * <p>新模型门店访问准入表没登记的路由一律 70006。2026-12-14 .81 上的 {@code a352a62cd} 就漏了
 * 刷卡退款、退回异常收款、店长授权、离线号段四组。清单 {@code pocket-biz-routes.tsv} 由
 * {@code scripts/gen-pocket-biz-routes.py} 从 Pocket 已提交源码生成（新 POST 路径已换成过滤器转去的旧路径，
 * 门店准入看到的就是旧路径）；Pocket 用常量拼出、生成器认不出的几条写在 {@link #BUILT_FROM_CONSTANTS}。
 */
class PocketRoutesAdmissionTest {

    /** Pocket 用常量拼路径（如 {@code "$PATH/offline"}），生成器看不出来的 */
    private static final String[][] BUILT_FROM_CONSTANTS = {
            {"POST", "/biz/auth/manager-grants/offline"},
            {"POST", "/biz/number/segment/allocate"},
    };

    @Test
    @DisplayName("★★★ Pocket 调用的 /biz 路由全部在门店准入表里登记（新模型门店不回 70006）")
    void everyPocketRouteIsAdmitted() throws IOException {
        List<String[]> routes = new ArrayList<>(List.of(BUILT_FROM_CONSTANTS));
        try (InputStream in = getClass().getResourceAsStream("/pocket-biz-routes.tsv")) {
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                if (!line.isBlank() && !line.startsWith("#")) routes.add(line.split("\t"));
            }
        }
        assertTrue(routes.size() > 300, "清单太短，生成器可能没读到 Pocket：" + routes.size());
        List<String> denied = new ArrayList<>();
        for (String[] r : routes) {
            String lane = StoreAdmissionRoutes.describe(r[0], r[1]);
            if (lane == null || lane.startsWith("DENY")) denied.add(r[0] + " " + r[1] + (r.length > 2 ? "  ← Pocket " + r[2] : ""));
        }
        assertTrue(denied.isEmpty(), "门店准入表没登记（ShopStoreMemberRoutes）：\n" + String.join("\n", denied));
    }
}
