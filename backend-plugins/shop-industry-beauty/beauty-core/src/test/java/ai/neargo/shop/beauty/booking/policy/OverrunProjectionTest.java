package ai.neargo.shop.beauty.booking.policy;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.beauty.booking.policy.OverrunProjection.Use;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** 谁被压到（TDD-美业全店排程与超时 AC5）。 */
class OverrunProjectionTest {
    private static Use use(String visit, int from, int to) {
        return new Use(visit, "R", 1, at(from), at(to));
    }

    private static Instant at(int minute) {
        return Instant.EPOCH.plusSeconds(minute * 60L);
    }

    private static List<String> hit(int capacity, List<Use> running, Use... booked) {
        return OverrunProjection.overlapped(running, List.of(booked), Map.of("R", capacity, "R2", 1)).stream()
                .map(Use::visit).toList();
    }

    @Test
    void onlyThoseReallyOverlappedAreListed() {
        var now = List.of(use("NOW", 600, 660));
        assertThat(hit(1, now, use("NEXT", 659, 700))).containsExactly("NEXT");
        assertThat(hit(1, now, use("TOUCHING", 660, 700))).isEmpty();
        assertThat(hit(1, now, use("NEXT", 650, 700), use("CHAINED", 690, 720))).containsExactly("NEXT");
        assertThat(hit(1, now, new Use("ELSEWHERE", "R2", 1, at(610), at(640)))).isEmpty();
    }

    /** 同一位客人的后一项本来就要等；人还没来的旧预约不是被这一段压到的。 */
    @Test
    void ownNextItemAndOlderBookingsAreNotOverlapped() {
        var now = List.of(use("NOW", 600, 660));
        assertThat(hit(1, now, use("NOW", 650, 700), use("OLD", 590, 620))).isEmpty();
        assertThat(hit(1, now, use("SAME_MINUTE", 600, 620))).containsExactly("SAME_MINUTE");
    }

    @Test
    void sharedRoomOnlyWhenFull() {
        var one = List.of(use("NOW", 600, 660));
        assertThat(hit(2, one, use("NEXT", 640, 700))).isEmpty();
        assertThat(hit(2, one, use("A", 640, 700), use("B", 650, 700))).containsExactly("A", "B");
        assertThat(hit(2, one, use("A", 640, 650), use("B", 650, 700))).isEmpty();
        assertThat(hit(2, List.of(use("NOW", 600, 660), use("NOW2", 610, 645)), use("NEXT", 640, 700)))
                .containsExactly("NEXT");
        assertThat(hit(2, one, use("NOW", 640, 700), use("NEXT", 640, 700))).as("自己的后一项不占名额").isEmpty();
    }
}
