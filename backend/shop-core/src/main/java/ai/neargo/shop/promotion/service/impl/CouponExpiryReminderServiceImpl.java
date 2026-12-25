package ai.neargo.shop.promotion.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Messages;
import ai.neargo.shop.common.StoreMarkets;
import ai.neargo.shop.promotion.config.PromotionFeatureProperties;
import ai.neargo.shop.promotion.entity.EntInstance;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.mapper.EntInstanceMapper;
import ai.neargo.shop.promotion.service.CouponExpiryReminderService;
import ai.neargo.shop.spi.member.MemberReachPort;
import ai.neargo.shop.spi.member.MemberReachPort.Notice;
import ai.neargo.shop.spi.pay.MarketPort;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 三步一批：把券占进一个批次（同时记下提醒到哪一档）→ 用批次号作防重键建触达任务 → 清掉批次号。
 *
 * <p>批次先落库再发，所以断在哪一步都能接：没清掉批次号的下一轮先补，名单和防重键都不变，发过的不会再发。
 */
@Service
public class CouponExpiryReminderServiceImpl implements CouponExpiryReminderService {

    private static final Logger log = LoggerFactory.getLogger(CouponExpiryReminderServiceImpl.class);
    private static final String TENANT = "MAIN";
    /** 一批多少张券，也就是一个触达任务最多点名多少会员 */
    private static final int BATCH = 200;
    /** 一轮最多新开多少批；上一轮没发完的另算，也是这个上限 */
    private static final int MAX_BATCHES = 50;

    private final EntInstanceMapper instances;
    private final MemberReachPort reach;
    private final PromotionFeatureProperties features;
    private final StoreMarkets markets;
    private final MarketPort marketFacts;

    public CouponExpiryReminderServiceImpl(EntInstanceMapper instances, MemberReachPort reach,
                                           PromotionFeatureProperties features, StoreMarkets markets,
                                           MarketPort marketFacts) {
        this.instances = instances;
        this.reach = reach;
        this.features = features;
        this.markets = markets;
        this.marketFacts = marketFacts;
    }

    @Override
    public Progress remind(Instant now) {
        ZoneId zone = marketFacts.find(markets.platform()).map(market -> ZoneId.of(market.timeZone()))
                .orElseThrow(() -> BizException.of(ErrorCode.BAD_REQUEST));
        LocalDateTime at = LocalDateTime.ofInstant(now, ZoneOffset.UTC);
        Progress done = new Progress(0, 0, false);
        for (String batch : instances.unfinishedReminders(TENANT, MAX_BATCHES)) {
            done = send(batch, zone, at, done);
        }
        int opened = 0;
        for (Window window : windows(now, zone)) {
            for (String entityNo : instances.reminderEntities(TENANT, PmtActivity.PLATFORM_ENTITY, window.days(), at,
                    window.from(), window.to())) {
                List<Long> due;
                while (!(due = instances.reminderDue(TENANT, entityNo, window.days(), at, window.from(),
                        window.to(), BATCH)).isEmpty()) {
                    if (opened++ == MAX_BATCHES) return new Progress(done.tasks(), done.failed(), true);
                    String batch = BizKey.next(BizKey.PROMO_EXPIRY_BATCH);
                    // 另一个实例抢先占走的不算在这一批里；一张都没占到就再查一次
                    if (instances.claimReminder(TENANT, due, window.days(), batch) > 0) {
                        done = send(batch, zone, at, done);
                    }
                }
            }
        }
        return done;
    }

    /** 一批失败不拦住后面的；批次号留在券上，下一轮重试 */
    private Progress send(String batch, ZoneId zone, LocalDateTime at, Progress done) {
        try {
            int sent = notifyHolders(batch, instances.reminderBatch(TENANT, batch), zone, at) ? 1 : 0;
            instances.finishReminder(TENANT, batch);
            return new Progress(done.tasks() + sent, done.failed(), done.more());
        } catch (RuntimeException e) {
            log.error("券到期提醒这一批没发成 batch={}", batch, e);
            return new Progress(done.tasks(), done.failed() + 1, done.more());
        }
    }

    private boolean notifyHolders(String batch, List<EntInstance> coupons, ZoneId zone, LocalDateTime at) {
        List<String> holders = coupons.stream().filter(coupon -> coupon.usableAt(at)).map(EntInstance::getUserNo)
                .distinct().toList();
        if (holders.isEmpty()) return false;
        // 一批只装同一主体、同一天到期的券
        EntInstance any = coupons.getFirst();
        String day = any.getEffectiveUntil().atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toLocalDate().toString();
        Locale locale = markets.localeOfEntity(any.getEntityNo());
        return reach.couponNotice(any.getEntityNo(), holders, new Notice(
                Messages.get(locale, "coupon.expiry.audience", day), Messages.get(locale, "coupon.expiry.title"),
                Messages.get(locale, "coupon.expiry.body", day)),
                "coupon-expiry:" + batch);
    }

    /** 从今天起每个到期日一段，归到够得着的最近一档：1、7 两档时，今明两天算 1 天档，其余算 7 天档 */
    private List<Window> windows(Instant now, ZoneId zone) {
        LocalDate today = now.atZone(zone).toLocalDate();
        List<Window> windows = new ArrayList<>();
        int ahead = 0;
        for (int days : features.getCouponExpiryReminder().getDaysBefore().stream().sorted().toList()) {
            for (; ahead <= days; ahead++) {
                LocalDate day = today.plusDays(ahead);
                LocalDateTime from = ahead == 0 ? LocalDateTime.ofInstant(now, ZoneOffset.UTC) : utc(day, zone);
                windows.add(new Window(days, from, utc(day.plusDays(1), zone)));
            }
        }
        return windows;
    }

    private static LocalDateTime utc(LocalDate day, ZoneId zone) {
        return LocalDateTime.ofInstant(day.atStartOfDay(zone).toInstant(), ZoneOffset.UTC);
    }

    /** 一个到期日的起止，UTC（与 {@code effective_until} 一致） */
    private record Window(int days, LocalDateTime from, LocalDateTime to) {
    }
}
