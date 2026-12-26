package ai.neargo.shop.common.time;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.TimeZone;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 业务时区是默认的 +08:00；JVM 按部署环境设成 UTC */
class TimeInputsTest {

    private final TimeZone before = TimeZone.getDefault();

    @BeforeEach
    void utcJvm() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
    }

    @AfterEach
    void restore() {
        TimeZone.setDefault(before);
    }

    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource({
            "2027-01-01T02:00:00Z,          2027-01-01T02:00:00Z",
            "2027-01-01T02:00:00.123Z,      2027-01-01T02:00:00.123Z",
            "2027-01-01T10:00:00+08:00,     2027-01-01T02:00:00Z",
            "2027-01-01T11:00:00+09:00,     2027-01-01T02:00:00Z",
            "2027-01-01T10:00:00,           2027-01-01T02:00:00Z",
            "2027-01-01T10:00,              2027-01-01T02:00:00Z",
            "2027-01-01,                    2026-12-31T16:00:00Z"})
    @DisplayName("带时区按时区，不带的按业务时区，只有日期取业务日开始")
    void parses(String raw, Instant expected) {
        assertThat(TimeInputs.instant(raw)).isEqualTo(expected);
        assertThat(TimeInputs.instant("  " + raw + " ")).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"garbage", "2027-13-01", "2027-02-30", "2027-01-01 10:00", "2027/01/01", "1800000000000",
            "2027-01-01T25:00"})
    @DisplayName("填错报请求参数有误，不当成没填")
    void rejectsMalformed(String raw) {
        assertThatThrownBy(() -> TimeInputs.instant(raw)).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
    }

    @Test
    @DisplayName("空与空白是没填")
    void blankIsMissing() {
        for (String raw : new String[] {null, "", "  "}) {
            assertThat(TimeInputs.instant(raw)).isNull();
            assertThat(TimeInputs.utc(raw)).isNull();
            assertThat(TimeInputs.jvmLocal(raw)).isNull();
        }
    }

    @Test
    @DisplayName("同一时刻写进两种列：UTC 列不受 JVM 时区影响，JVM 列跟着变")
    void storageForms() {
        String raw = "2027-01-01T10:00";
        assertThat(TimeInputs.utc(raw)).isEqualTo(LocalDateTime.of(2027, 1, 1, 2, 0));
        assertThat(TimeInputs.jvmLocal(raw)).isEqualTo(LocalDateTime.of(2027, 1, 1, 2, 0));
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"));
        assertThat(TimeInputs.utc(raw)).isEqualTo(LocalDateTime.of(2027, 1, 1, 2, 0));
        assertThat(TimeInputs.jvmLocal(raw)).isEqualTo(LocalDateTime.of(2027, 1, 1, 11, 0));
    }
}
