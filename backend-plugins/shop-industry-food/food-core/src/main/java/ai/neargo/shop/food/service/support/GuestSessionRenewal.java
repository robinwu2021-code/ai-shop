package ai.neargo.shop.food.service.support;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.food.entity.FnbGuestSession;
import ai.neargo.shop.food.entity.FnbTableToken;
import ai.neargo.shop.food.mapper.FoodMappers.GuestSessionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableTokenMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 扫码会话续期：客人还在操作，剩余不足 20 分钟就顺延到 30 分钟后；从入桌起最长 4 小时，不超过桌码到期。
 * 只由核对过会话凭据的顾客入口调用。已撤销、已过期的会话续不活；版本号不动，店员手上的版本照样能用。
 */
public class GuestSessionRenewal {
    private static final Logger LOG = LoggerFactory.getLogger(GuestSessionRenewal.class);
    private static final Duration LOW = Duration.ofMinutes(20);
    private static final Duration EXTEND = Duration.ofMinutes(30);
    private static final Duration LONGEST = Duration.ofHours(4);

    private final GuestSessionMapper sessions;
    private final TableTokenMapper tokens;
    private final Clock clock;

    public GuestSessionRenewal(GuestSessionMapper sessions, TableTokenMapper tokens, Clock clock) {
        this.sessions = sessions;
        this.tokens = tokens;
        this.clock = clock;
    }

    /** 续期没成不影响这次请求：最坏是客人到时间重新扫码。 */
    public void renew(FnbGuestSession guest) {
        if (guest.getTableNo() == null || guest.getExpiresAt() == null || guest.getCreatedAt() == null
                || guest.getScope() == null || !guest.getScope().contains("TABLE_MENU")
                || TransactionSynchronizationManager.isActualTransactionActive()) return;
        var now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        var expires = guest.getExpiresAt().toInstant(ZoneOffset.UTC);
        if (!expires.isAfter(now) || !expires.isBefore(now.plus(LOW))) return;
        try {
            DataScopeContext.executeWithoutScope(() -> extend(guest, now, expires));
        } catch (RuntimeException missed) {
            LOG.warn("guest session {} renewal skipped", guest.getSessionNo(), missed);
        }
    }

    private Integer extend(FnbGuestSession guest, Instant now, Instant expires) {
        var token = tokens.selectOne(Wrappers.<FnbTableToken>lambdaQuery()
                .eq(FnbTableToken::getEntityNo, guest.getEntityNo())
                .eq(FnbTableToken::getTableNo, guest.getTableNo())
                .isNull(FnbTableToken::getRevokedAt)
                .last("LIMIT 1"));
        if (token == null) return 0;
        // 会话的创建时间由公共填充按本机时区写，到期时间是 UTC
        var target = Stream.of(now.plus(EXTEND),
                        guest.getCreatedAt().atZone(ZoneId.systemDefault()).toInstant().plus(LONGEST),
                        token.getExpiresAt().toInstant(ZoneOffset.UTC))
                .min(Instant::compareTo).orElseThrow();
        if (!target.isAfter(expires)) return 0;
        return sessions.update(null, Wrappers.<FnbGuestSession>lambdaUpdate()
                .eq(FnbGuestSession::getEntityNo, guest.getEntityNo())
                .eq(FnbGuestSession::getSessionNo, guest.getSessionNo())
                .isNull(FnbGuestSession::getRevokedAt)
                .eq(FnbGuestSession::getExpiresAt, guest.getExpiresAt())
                .gt(FnbGuestSession::getExpiresAt, utc(now))
                .set(FnbGuestSession::getExpiresAt, utc(target))
                .set(FnbGuestSession::getUpdatedAt, LocalDateTime.now()));
    }

    private static LocalDateTime utc(Instant at) {
        return LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }
}
