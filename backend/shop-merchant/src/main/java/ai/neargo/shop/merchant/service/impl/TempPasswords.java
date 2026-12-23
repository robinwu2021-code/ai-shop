package ai.neargo.shop.merchant.service.impl;

import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 门店型员工的临时密码（19 号方案 §15.3）。
 *
 * <p>只由这里生成：4 位数字（2026-12-23 用户定，方便当面念给员工）；老板、店长、开发都不能指定。
 * 原文只在发放接口的响应里出现一次 —— 落库的是 {@code usr_identity} 里的 bcrypt 哈希（由调用方经
 * {@code AuthService.setPassword} 写入），这里不打日志、不进审计。
 *
 * <p>位数短，靠三件事兜底：登录失败按人、门店、设备、IP 限流（{@code StoreLoginGuard}），24 小时过期，首次登录必须改密。
 *
 * <p>同一个 {@code Idempotency-Key} 10 分钟内重放返回同一个临时密码（A12）：原文只放在本机内存里，
 * 多实例或重启后重放会发一个新的 —— 那时旧的随即失效，员工拿到的总是最后一次显示的那个。
 */
@Component
public class TempPasswords {

    static final String ALPHABET = "0123456789";
    static final int LENGTH = 4;
    public static final Duration VALID_FOR = Duration.ofHours(24);
    static final Duration REPLAY_WINDOW = Duration.ofMinutes(10);

    private final SecureRandom random = new SecureRandom();
    private final Map<String, Issued> replays = new ConcurrentHashMap<>();
    private final Clock clock;

    public TempPasswords() {
        this(Clock.systemDefaultZone());
    }

    TempPasswords(Clock clock) {
        this.clock = clock;
    }

    /** 一次发放：原文 + 过期时间（与库里 {@code temp_pwd_expires_at} 同一时区口径：服务器本地时间） */
    public record Issued(String mchAccountNo, String password, LocalDateTime expiresAt, Instant replayUntil) {
        @Override
        public String toString() {
            return "Issued[" + mchAccountNo + ", expiresAt=" + expiresAt + "]";
        }
    }

    public Issued issue(String mchAccountNo) {
        StringBuilder sb = new StringBuilder(LENGTH);
        for (int i = 0; i < LENGTH; i++) sb.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        return new Issued(mchAccountNo, sb.toString(), LocalDateTime.now(clock).plus(VALID_FOR),
                clock.instant().plus(REPLAY_WINDOW));
    }

    public boolean expired(LocalDateTime expiresAt) {
        return expiresAt != null && expiresAt.isBefore(LocalDateTime.now(clock));
    }

    /** 同键重放：10 分钟内、同一个员工，返回上次的那个 */
    public Optional<Issued> replay(String scopedKey, String mchAccountNo) {
        replays.values().removeIf(i -> i.replayUntil().isBefore(clock.instant()));
        Issued hit = replays.get(scopedKey);
        return hit != null && hit.mchAccountNo().equals(mchAccountNo) ? Optional.of(hit) : Optional.empty();
    }

    public void remember(String scopedKey, Issued issued) {
        replays.put(scopedKey, issued);
    }

    /** 测试用：把时钟拨到指定时刻 */
    static Clock fixed(Instant at) {
        return Clock.fixed(at, ZoneId.systemDefault());
    }
}
