package ai.neargo.shop.common.time;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * 毫秒时间戳与库里按 UTC 存的 {@code datetime} 之间的换算。
 * 接口仍收发毫秒、库里改存 {@code datetime} 的表都从这里换，不要各写一份，也不要用 JVM 默认时区换。
 */
public final class UtcTime {

    private UtcTime() {
    }

    /** 毫秒时间戳 → 库里的 UTC 时间；空进空出 */
    public static LocalDateTime of(Long epochMilli) {
        return epochMilli == null ? null
                : LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMilli), ZoneOffset.UTC);
    }

    /** 库里的 UTC 时间 → 毫秒时间戳；空进空出 */
    public static Long millis(LocalDateTime utc) {
        return utc == null ? null : utc.toInstant(ZoneOffset.UTC).toEpochMilli();
    }
}
