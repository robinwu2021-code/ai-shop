package ai.neargo.shop.storedvalue.service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

/** 储值的业务时间列都存 UTC，精确到毫秒；对外是毫秒时间戳。 */
public final class StoredValueTimes {

    private StoredValueTimes() {
    }

    public static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MILLIS);
    }

    public static Long millis(LocalDateTime utc) {
        return utc == null ? null : utc.toInstant(ZoneOffset.UTC).toEpochMilli();
    }
}
