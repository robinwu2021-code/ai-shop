package ai.neargo.shop.common.time;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class TimeSpanTest {

    @Test
    void nothingStaysNothing() {
        assertThat(TimeSpan.union(List.of())).isEmpty();
    }

    @Test
    void touchingAndOverlappingSpansBecomeOneAndGapsStay() {
        assertThat(TimeSpan.union(spans(0, 10, 10, 20, 15, 30, 31, 40))).isEqualTo(spans(0, 30, 31, 40));
    }

    /** 后一段整个落在前一段里时，结束时刻不能被它拉早 */
    @Test
    void aContainedSpanDoesNotShortenTheOuterOne() {
        assertThat(TimeSpan.union(spans(0, 100, 10, 20, 90, 95))).isEqualTo(spans(0, 100));
    }

    @Test
    void inputOrderDoesNotMatterAndInputIsNotChanged() {
        var input = spans(31, 40, 0, 10, 10, 20);
        assertThat(TimeSpan.union(input)).isEqualTo(spans(0, 20, 31, 40));
        assertThat(input).isEqualTo(spans(31, 40, 0, 10, 10, 20));
    }

    private static List<TimeSpan> spans(long... seconds) {
        return Stream.iterate(0, i -> i < seconds.length, i -> i + 2)
                .map(i -> new TimeSpan(Instant.ofEpochSecond(seconds[i]), Instant.ofEpochSecond(seconds[i + 1]))).toList();
    }
}
