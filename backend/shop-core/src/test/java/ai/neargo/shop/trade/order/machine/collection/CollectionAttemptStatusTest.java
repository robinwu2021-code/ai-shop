package ai.neargo.shop.trade.order.machine.collection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Set;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class CollectionAttemptStatusTest {

    /** 在收的名单与库里生成列 active_key 的名单一致：改一边不改另一边，唯一键就挡不住第二笔收款 */
    @Test
    void activeListEqualsTheGeneratedColumn() throws IOException {
        String ddl = Files.readString(Path.of("src/main/resources/db/n_trade/V5__trade_alignment_and_active_key.sql"));
        var m = Pattern.compile("`active_key`.*?`status` IN (\\([^)]*\\)) THEN `store_order_no`").matcher(ddl);
        assertThat(m.find()).isTrue();
        assertThat(list(m.group(1))).isEqualTo(CollectionAttemptStatus.UNRESOLVED);
        assertThat(list(CollectionAttemptStatus.ACTIVE_SQL)).isEqualTo(CollectionAttemptStatus.ACTIVE);
    }

    @Test
    void finishedMoneyNeverChangesAgainAndEveryTargetIsAKnownStatus() {
        assertThat(CollectionAttemptStatus.NEXT.get("SUCCEEDED")).isEmpty();
        assertThat(CollectionAttemptStatus.NEXT.get("RETURNED")).isEmpty();
        CollectionAttemptStatus.NEXT.values().forEach(to ->
                assertThat(CollectionAttemptStatus.NEXT.keySet()).containsAll(to));
        assertThatThrownBy(() -> CollectionAttemptStatus.move("MAIN", "A", Set.of("SUCCEEDED"), "PENDING",
                LocalDateTime.now())).isInstanceOf(IllegalArgumentException.class);
    }

    /** 落定与迁移用同一张允许表；落定一律记收尾时间，迁移到占用状态时清掉 */
    @Test
    void settleFollowsTheSameRulesAndAlwaysStampsTheSettledTime() {
        var now = LocalDateTime.now();
        assertThatThrownBy(() -> CollectionAttemptStatus.settle("MAIN", "A", Set.of("SUCCEEDED"), "EXCEPTION", now))
                .isInstanceOf(IllegalArgumentException.class);
        var settled = CollectionAttemptStatus.settle("MAIN", "A", Set.of("PENDING"), "EXCEPTION", now);
        var moved = CollectionAttemptStatus.move("MAIN", "A", Set.of("PENDING"), "EXCEPTION", now);
        assertThat(settled.getSqlSet()).contains("status=").contains("settled_at=");
        settled.getSqlSet();
        moved.getSqlSet();
        assertThat(settled.getParamNameValuePairs().values()).doesNotContainNull().contains(now);
        assertThat(moved.getParamNameValuePairs().values()).containsNull();
    }

    /** 生产代码里只有本类写收款尝试的 status 列 */
    @Test
    void onlyThisClassWritesTheStatusColumnOfAnAttempt() throws IOException {
        var direct = Pattern.compile("UpdateWrapper<OrdTerminalPayment>\\(\\)[^;]*?\\.set\\(\"status\"", Pattern.DOTALL);
        try (var files = Files.walk(Path.of("..")) ) {
            var hits = files.filter(f -> f.toString().contains("/src/main/java/") && f.toString().endsWith(".java"))
                    .filter(f -> !f.getFileName().toString().equals("CollectionAttemptStatus.java"))
                    .filter(f -> {
                        try {
                            return direct.matcher(Files.readString(f)).find();
                        } catch (IOException e) {
                            throw new java.io.UncheckedIOException(e);
                        }
                    }).map(f -> f.getFileName().toString()).sorted().toList();
            assertThat(hits).as("绕过 CollectionAttemptStatus 直接写 status 的生产类").isEmpty();
        }
    }

    private static Set<String> list(String sql) {
        return Set.copyOf(Arrays.asList(sql.replaceAll("[()' ]", "").split(",")));
    }
}
