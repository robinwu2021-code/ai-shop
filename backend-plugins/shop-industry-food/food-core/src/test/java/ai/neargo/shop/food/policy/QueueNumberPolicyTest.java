package ai.neargo.shop.food.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** 短号的字母与流水。 */
class QueueNumberPolicyTest {
    @Test void prefixFollowsPartySize() {
        assertThat(java.util.stream.IntStream.of(1, 2, 3, 4, 5, 8, 9, 1000).mapToObj(QueueNumberPolicy::prefix))
                .containsExactly("A", "A", "B", "B", "C", "C", "D", "D");
        assertThatThrownBy(() -> QueueNumberPolicy.prefix(0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void sequenceStartsAtOneAndGrowsPastTwoDigits() {
        assertThat(QueueNumberPolicy.next("A", null)).isEqualTo("A01");
        assertThat(QueueNumberPolicy.next("A", "A09")).isEqualTo("A10");
        assertThat(QueueNumberPolicy.next("B", "B99")).isEqualTo("B100");
        assertThat(QueueNumberPolicy.next("B", "B100")).isEqualTo("B101");
    }
}
