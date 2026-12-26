package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 微信 access_token 只由 {@code WxAccessToken} 去取。此前六个通道各取各的、各存一份：
 * 一个通道强刷，另外五份当场作废，最长两小时才恢复。再多一份缓存，就又回到那个样子。
 */
class WxAccessTokenSingleSourceTest {

    private static final String OWNER = "backend/shop-base/src/main/java/ai/neargo/shop/common/wx/WxAccessToken.java";

    @Test
    @DisplayName("★★★ 主代码（含插件）里只有 WxAccessToken 请求 stable_token / cgi-bin/token")
    void onlyOneClassFetchesWechatTokens() throws IOException {
        Path root = Path.of("../..").toAbsolutePath().normalize();
        List<String> fetching = new ArrayList<>();
        for (String dir : List.of("backend", "backend-plugins")) {
            try (Stream<Path> files = Files.walk(root.resolve(dir))) {
                for (Path file : files.filter(p -> p.toString().endsWith(".java"))
                        .filter(p -> p.toString().contains("/src/main/java/")).toList()) {
                    String source = Files.readString(file);
                    if (source.contains("stable_token\"") || source.contains("cgi-bin/token")) {
                        fetching.add(root.relativize(file).toString());
                    }
                }
            }
        }
        assertThat(fetching).as("改用 WxAccessTokens.of(host, appid, secret).call(...)").containsExactly(OWNER);
    }
}
