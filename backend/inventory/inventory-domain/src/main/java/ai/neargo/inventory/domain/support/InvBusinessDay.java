package ai.neargo.inventory.domain.support;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;

/**
 * 业务日（docs/technical/TDD-统一业务时区.md §2.3）：与商城 {@code shop-base} 的 {@code BusinessCalendar} 同一个配置键
 * {@value #PROPERTY}、同样语义 —— 固定 UTC 偏移，默认 {@code +08:00}，地区名启动即报错。
 * 进销存不依赖 shop-base，所以在这里按契约另读一份。
 * 按日查：单据的发生时间由 {@code LocalDateTime.now()} 写入（进程时区；容器 {@code -Duser.timezone=UTC} 即 UTC），
 * 所以区间换算到同一个时区 —— 生产上就是 UTC 半开区间，测试 JVM 用别的时区也一致。
 */
@Component
public class InvBusinessDay {

    public static final String PROPERTY = "shop.business-zone";
    public static final String DEFAULT_ZONE = "+08:00";

    private final ZoneOffset zone;
    private final Clock clock;
    /** 库里 LocalDateTime 的时区 = 写入方 LocalDateTime.now() 的时区 */
    private final ZoneId stored;

    @Autowired
    public InvBusinessDay(@Value("${" + PROPERTY + ":" + DEFAULT_ZONE + "}") String zone) {
        this(parse(zone), Clock.systemUTC(), ZoneId.systemDefault());
    }

    public InvBusinessDay(ZoneOffset zone, Clock clock, ZoneId stored) {
        this.zone = zone;
        this.clock = clock;
        this.stored = stored;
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

    public LocalDate today() {
        return clock.instant().atOffset(zone).toLocalDate();
    }

    /** 业务日 {@code day} 零点，换成库里的时间（含） */
    public LocalDateTime start(LocalDate day) {
        return LocalDateTime.ofInstant(day.atStartOfDay().toInstant(zone), stored);
    }

    /** 次日零点，换成库里的时间（不含） */
    public LocalDateTime end(LocalDate day) {
        return start(day.plusDays(1));
    }

    /** 宿主冻结的业务日边界（含切点）换成库里的时间 */
    public LocalDateTime stored(Instant at) {
        return LocalDateTime.ofInstant(at, stored);
    }

    /** {@code [from, to)} 是否含此刻 */
    public boolean covers(Instant from, Instant to) {
        Instant now = clock.instant();
        return !now.isBefore(from) && now.isBefore(to);
    }
}
