package ai.neargo.shop.common.time;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;

/**
 * 业务日历：全系统唯一的业务时区（{@code shop.business-zone}，固定 UTC 偏移，默认 {@code +08:00}）。
 * 「业务今天」「某时刻落在哪个业务日」「某业务日从 UTC 几点开始」都从这里取，不要再各自写死时区或用 JVM 默认时区。
 * 库里的 {@code LocalDateTime} 有的按 UTC 存、有的按写入它的 JVM 的时区存，所以边界两种都给，见 {@link DayRange}。
 * 门店有自己的时区时用 {@link #in} 换过去，不在零点切日的用 {@link #cutover} 换过去，算法还是这一份。
 * 见 docs/technical/TDD-统一业务时区.md、docs/technical/TDD-汇总切日不随时区变.md。
 */
public final class BusinessCalendar {

    /** 配置键；环境变量写法 {@code SHOP_BUSINESS_ZONE} */
    public static final String PROPERTY = "shop.business-zone";
    public static final String DEFAULT_ZONE = "+08:00";

    /** 给 {@code @Scheduled(zone=…)} 这类按 TimeZone ID 读的地方：由 {@link BusinessZoneEnvironment} 写成 {@code GMT+08:00} 形式 */
    public static final String TIMEZONE_PROPERTY = "shop.business-timezone";

    private static volatile BusinessCalendar current =
            new BusinessCalendar(ZoneOffset.of(DEFAULT_ZONE), Clock.systemUTC());

    private final ZoneId zone;
    private final Clock clock;
    /** 「按 JVM 时区存」的列实际用的时区；空 = 当前 JVM 的默认时区 */
    private final ZoneId storage;
    /** 一个业务日从当地几点开始 */
    private final LocalTime dayStart;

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

    public BusinessCalendar(ZoneId zone, Clock clock) {
        this(zone, clock, null);
    }

    /** @param storage 「按 JVM 时区存」的列用的时区，测试里显式给，不用改进程的默认时区 */
    public BusinessCalendar(ZoneId zone, Clock clock, ZoneId storage) {
        this(zone, clock, storage, LocalTime.MIDNIGHT);
    }

    private BusinessCalendar(ZoneId zone, Clock clock, ZoneId storage, LocalTime dayStart) {
        this.zone = zone;
        this.clock = clock;
        this.storage = storage;
        this.dayStart = dayStart;
    }

    /** 同一套算法换成另一个时区（门店所在市场的时区） */
    public BusinessCalendar in(ZoneId other) {
        return new BusinessCalendar(other, clock, storage, dayStart);
    }

    /** 改成当地零点后第几分钟切日（0–1439）：跨零点营业的店，切日前仍算前一天 */
    public BusinessCalendar cutover(int minute) {
        return new BusinessCalendar(zone, clock, storage, LocalTime.ofSecondOfDay(minute * 60L));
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

    public ZoneId zone() {
        return zone;
    }

    private ZoneId storage() {
        return storage == null ? ZoneId.systemDefault() : storage;
    }

    /** {@code from} 到 {@code to}（都含当天，空 = 今天）对应的时刻。先后顺序由调用方判 */
    public DayRange range(LocalDate from, LocalDate to) {
        // 只读一次时钟：跨零点时两头不会落在不同的「今天」
        LocalDate today = today();
        LocalDate first = from == null ? today : from;
        LocalDate last = to == null ? today : to;
        LocalDate next = last.plusDays(1);
        return new DayRange(first, last, startUtc(first), startUtc(next), dayStartLocal(first), dayStartLocal(next),
                startMillis(first), startMillis(next));
    }

    /** 调用方已经定好起止的一段时刻，左闭右开；{@code to} 要晚于 {@code from} */
    public DayRange between(Instant from, Instant to) {
        return new DayRange(dateOf(from), dateOf(to.minusNanos(1)), LocalDateTime.ofInstant(from, ZoneOffset.UTC),
                LocalDateTime.ofInstant(to, ZoneOffset.UTC), LocalDateTime.ofInstant(from, storage()),
                LocalDateTime.ofInstant(to, storage()), from.toEpochMilli(), to.toEpochMilli());
    }

    /** 业务今天 */
    public LocalDate today() {
        return dateOf(clock.instant());
    }

    /** 这一时刻属于哪个业务日 */
    public LocalDate dateOf(Instant at) {
        LocalDateTime local = LocalDateTime.ofInstant(at, zone);
        return local.toLocalTime().isBefore(dayStart) ? local.toLocalDate().minusDays(1) : local.toLocalDate();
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
        return LocalDateTime.ofInstant(startOf(day), storage());
    }

    /** 业务今天开始的毫秒时间戳 */
    public long todayStartMillis() {
        return startMillis(today());
    }

    /** 业务今天开始时刻在 JVM 时区下的本地时间（与库里 DATETIME 列比较） */
    public LocalDateTime todayStartLocal() {
        return dayStartLocal(today());
    }

    /** 按 JVM 时区写进库的 DATETIME 属于哪个业务日 */
    public LocalDate dateOfLocal(LocalDateTime jvmLocal) {
        return dateOf(jvmLocal.atZone(storage()).toInstant());
    }

    /** 库里按 UTC 存的时间属于哪个业务日 */
    public LocalDate dateOfUtc(LocalDateTime utc) {
        return dateOf(utc.toInstant(ZoneOffset.UTC));
    }

    /** 业务日开始的时刻；按日查用半开区间 [startOf(d), startOf(d + 1)) */
    public Instant startOf(LocalDate day) {
        return day.atTime(dayStart).atZone(zone).toInstant();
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
