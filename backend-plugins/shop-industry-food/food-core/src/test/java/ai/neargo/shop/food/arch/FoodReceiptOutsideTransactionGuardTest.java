package ai.neargo.shop.food.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * 回执在平台库、立即生效：它要包在业务事务外面，数据提交成功后才记「完成」
 * （TDD-餐饮设定保存假成功）。反过来写，提交失败后同一请求重试会回成功，数据却没写。
 * 只认得直接写在一起的两层；事务藏在别的方法里的看不出来。
 */
class FoodReceiptOutsideTransactionGuardTest {
    private static final Pattern RECEIPT_INSIDE = Pattern.compile(
            "(?:execute\\(\\s*\\w+\\s*->|\\b(?:tx|transaction)\\(\\s*\\(\\)\\s*->)\\s*(?:\\{\\s*)?(?:return\\s+)?"
                    + "(?:this\\.)?idem\\w*\\s*\\.execute\\(");

    /** 还没改的，改一个删一个，不许加。 */
    private static final List<String> PENDING = List.of("BusinessCloseServiceImpl.java",
            "BusinessShareServiceImpl.java", "CheckCartServiceImpl.java", "DiningSessionServiceImpl.java",
            "KitchenTaskServiceImpl.java");

    @Test
    void receiptsWrapTheTransactionNotTheOtherWayRound() throws IOException {
        var found = new ArrayList<String>();
        for (var file : FoodSources.mainJavaFiles()) {
            if (RECEIPT_INSIDE.matcher(Files.readString(file)).find()) found.add(file.getFileName().toString());
        }
        assertThat(found).containsExactlyInAnyOrderElementsOf(PENDING);
    }

    @Test
    void theGuardSeesBothWaysOfWritingIt() {
        assertThat(RECEIPT_INSIDE.matcher("write.execute(tx ->\n  idem.execute(key,").find()).isTrue();
        assertThat(RECEIPT_INSIDE.matcher("return tx(() -> idempotency.execute(key,").find()).isTrue();
        assertThat(RECEIPT_INSIDE.matcher("idem.execute(key, T.class, () -> write.execute(tx -> {").find()).isFalse();
    }
}
