package ai.neargo.shop.promotion.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Messages;
import ai.neargo.shop.common.StoreMarkets;
import ai.neargo.shop.promotion.config.PromotionFeatureProperties;
import ai.neargo.shop.promotion.entity.EntInstance;
import ai.neargo.shop.promotion.entity.EntTemplate;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.mapper.EntInstanceMapper;
import ai.neargo.shop.promotion.service.CouponExpiryReminderService;
import ai.neargo.shop.spi.member.MemberReachPort;
import ai.neargo.shop.spi.member.MemberReachPort.Notice;
import ai.neargo.shop.spi.pay.MarketPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * 到期日 = 今天 + N（平台市场的日历日）。按主体、按主键分页，一页一个触达任务。
 *
 * <p>防重靠触达任务的唯一键（主体 + 防重键）。键里有页号，所以<b>分页要把已用、已撤的券也算进去</b>：
 * 只翻还能用的，中途有人用掉一张，后面每一页的边界都会挪，重跑就会把人漏掉或再发一遍。
 */
@Service
public class CouponExpiryReminderServiceImpl implements CouponExpiryReminderService {

    private static final String TENANT = "MAIN";
    /** 一页多少张券，也就是一个触达任务最多点名多少会员 */
    private static final int PAGE = 200;
    /** 次卡、储值不在这里提醒 */
    private static final List<String> COUPON_KINDS = List.of(EntTemplate.ORDER_COUPON, EntTemplate.STORE_EXCHANGE);
    private static final List<String> EVERY_STATUS = List.of(EntInstance.ACTIVE, EntInstance.EXHAUSTED,
            EntInstance.EXPIRED, EntInstance.REVOKED);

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
    public int remind(Instant now) {
        ZoneId zone = marketFacts.find(markets.platform()).map(market -> ZoneId.of(market.timeZone()))
                .orElseThrow(() -> BizException.of(ErrorCode.BAD_REQUEST));
        int tasks = 0;
        for (int days : features.getCouponExpiryReminder().getDaysBefore()) {
            Tier tier = Tier.of(days, now.atZone(zone).toLocalDate().plusDays(days), zone);
            for (String entityNo : instances.entitiesWithExpiring(TENANT, PmtActivity.PLATFORM_ENTITY,
                    tier.from(), tier.to())) {
                tasks += remindEntity(entityNo, tier, LocalDateTime.ofInstant(now, ZoneOffset.UTC));
            }
        }
        return tasks;
    }

    private int remindEntity(String entityNo, Tier tier, LocalDateTime now) {
        int tasks = 0;
        long last = 0;
        for (int page = 0; ; page++) {
            List<EntInstance> rows = instances.selectList(Wrappers.<EntInstance>lambdaQuery()
                    .eq(EntInstance::getTenantNo, TENANT).eq(EntInstance::getEntityNo, entityNo)
                    .in(EntInstance::getStatus, EVERY_STATUS).in(EntInstance::getKind, COUPON_KINDS)
                    .ge(EntInstance::getEffectiveUntil, tier.from()).lt(EntInstance::getEffectiveUntil, tier.to())
                    .gt(EntInstance::getId, last).orderByAsc(EntInstance::getId).last("LIMIT " + PAGE));
            if (rows.isEmpty()) return tasks;
            List<String> holders = rows.stream().filter(coupon -> coupon.usableAt(now))
                    .map(EntInstance::getUserNo).distinct().toList();
            if (!holders.isEmpty() && reach.couponNotice(entityNo, holders, tier.notice(), tier.key(page))) tasks++;
            if (rows.size() < PAGE) return tasks;
            last = rows.getLast().getId();
        }
    }

    /** 一档提醒：{@code from}、{@code to} 是到期日那一天的起止，UTC（与 {@code effective_until} 一致） */
    private record Tier(int days, LocalDate day, LocalDateTime from, LocalDateTime to) {

        static Tier of(int days, LocalDate day, ZoneId zone) {
            return new Tier(days, day, utc(day, zone), utc(day.plusDays(1), zone));
        }

        private static LocalDateTime utc(LocalDate day, ZoneId zone) {
            return LocalDateTime.ofInstant(day.atStartOfDay(zone).toInstant(), ZoneOffset.UTC);
        }

        String key(int page) {
            return "coupon-expiry:" + days + ":" + day.format(DateTimeFormatter.BASIC_ISO_DATE) + ":" + page;
        }

        Notice notice() {
            return new Notice(Messages.get("coupon.expiry.audience", day.toString()),
                    Messages.get("coupon.expiry.title"), Messages.get("coupon.expiry.body", day.toString()));
        }
    }
}
