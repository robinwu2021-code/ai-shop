package ai.neargo.shop.common.time;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;

/**
 * 业务日历：全系统唯一的业务时区（{@code shop.business-zone}，固定 UTC 偏移，默认 {@code +08:00}）。
 * 「业务今天」「某时刻落在哪个业务日」「某业务日从 UTC 几点开始」都从这里取，不要再各自写死时区或用 JVM 默认时区。
 * 库里的 {@code LocalDateTime} 按 UTC 存，所以边界同时给 {@link Instant} 与 UTC {@link LocalDateTime} 两种。
 * 见 docs/technical/TDD-统一业务时区.md。
 */
public final class BusinessCalendar {

    /** 配置键；环境变量写法 {@code SHOP_BUSINESS_ZONE} */
    public static final String PROPERTY = "shop.business-zone";
    public static final String DEFAULT_ZONE = "+08:00";

    /** 给 {@code @Scheduled(zone=…)} 这类按 TimeZone ID 读的地方：由 {@link BusinessZoneEnvironment} 写成 {@code GMT+08:00} 形式 */
    public static final String TIMEZONE_PROPERTY = "shop.business-timezone";

    private static volatile BusinessCalendar current =
            new BusinessCalendar(ZoneOffset.of(DEFAULT_ZONE), Clock.systemUTC());

    private final ZoneOffset zone;
    private final Clock clock;

    /**
     * 进程内生效的业务日历。启动时 {@link BusinessZoneEnvironment} 按配置装好；没起 Spring 的单测里是默认 +08:00。
     * 给不方便注入的地方（静态工具、手工 new 的类）用；能注入 bean 的照样可以注入。
     */
    public static BusinessCalendar current() {
        return current;
    }

    static void install(BusinessCalendar calendar) {
        current = calendar;
    }

    public BusinessCalendar(ZoneOffset zone, Clock clock) {
        this.zone = zone;
        this.clock = clock;
    }

    /** 按配置值建；只接受固定偏移（{@code +08:00}、{@code UTC+8}、{@code GMT+05:30}），地区名（如 Asia/Taipei）启动即拒绝 */
    public static BusinessCalendar of(String zone, Clock clock) {
        return new BusinessCalendar(parse(zone), clock);
    }

    public static ZoneOffset parse(String zone) {
        String text = zone == null || zone.isBlank() ? DEFAULT_ZONE : zone.trim();
        ZoneId id;
        try {
            id = ZoneId.of(text);
        } catch (DateTimeException e) {
            throw new IllegalArgumentException(PROPERTY + " 不是合法的 UTC 偏移：" + text, e);
        }
        if (id.normalized() instanceof ZoneOffset offset) {
            return offset;
        }
        throw new IllegalArgumentException(PROPERTY + " 只接受固定 UTC 偏移（如 +08:00、UTC+8），不接受地区名：" + text);
    }

    public ZoneOffset zone() {
        return zone;
    }

    /** 业务今天 */
    public LocalDate today() {
        return dateOf(clock.instant());
    }

    /** 这一时刻属于哪个业务日 */
    public LocalDate dateOf(Instant at) {
        return at.atOffset(zone).toLocalDate();
    }

    /** 毫秒时间戳属于哪个业务日 */
    public LocalDate dateOfMillis(long epochMilli) {
        return dateOf(Instant.ofEpochMilli(epochMilli));
    }

    /** 业务日开始的毫秒时间戳；按日查用半开区间 [startMillis(d), startMillis(d + 1)) */
    public long startMillis(LocalDate day) {
        return startOf(day).toEpochMilli();
    }

    /**
     * 业务日开始时刻在 <b>JVM 时区</b>下的本地时间：与 {@code LocalDateTime.now()} 写进库的 DATETIME 列直接比较。
     * 那些列按 JVM 时区存（81 容器是 UTC），所以不能拿 {@code day.atStartOfDay()} 去比。
     */
    public LocalDateTime dayStartLocal(LocalDate day) {
        return LocalDateTime.ofInstant(startOf(day), ZoneId.systemDefault());
    }

    /** 业务今天零点的毫秒时间戳 */
    public long todayStartMillis() {
        return startMillis(today());
    }

    /** 业务今天零点在 JVM 时区下的本地时间（与库里 DATETIME 列比较） */
    public LocalDateTime todayStartLocal() {
        return dayStartLocal(today());
    }

    /** 按 JVM 时区写进库的 DATETIME 属于哪个业务日 */
    public LocalDate dateOfLocal(LocalDateTime jvmLocal) {
        return dateOf(jvmLocal.atZone(ZoneId.systemDefault()).toInstant());
    }

    /** 库里按 UTC 存的时间属于哪个业务日 */
    public LocalDate dateOfUtc(LocalDateTime utc) {
        return dateOf(utc.toInstant(ZoneOffset.UTC));
    }

    /** 业务日开始的时刻；按日查用半开区间 [startOf(d), startOf(d + 1)) */
    public Instant startOf(LocalDate day) {
        return day.atStartOfDay().toInstant(zone);
    }

    /** 业务日开始时刻的 UTC 本地时间，直接与库里的 UTC 列比较 */
    public LocalDateTime startUtc(LocalDate day) {
        return LocalDateTime.ofInstant(startOf(day), ZoneOffset.UTC);
    }

    /** 下一业务日开始时刻的 UTC 本地时间（区间上界，不含） */
    public LocalDateTime endUtc(LocalDate day) {
        return startUtc(day.plusDays(1));
    }
}
