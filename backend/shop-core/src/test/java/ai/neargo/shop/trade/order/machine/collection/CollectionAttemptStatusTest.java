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

    private static Set<String> list(String sql) {
        return Set.copyOf(Arrays.asList(sql.replaceAll("[()' ]", "").split(",")));
    }
}
