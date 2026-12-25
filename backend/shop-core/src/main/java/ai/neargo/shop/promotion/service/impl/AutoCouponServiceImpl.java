package ai.neargo.shop.promotion.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Messages;
import ai.neargo.shop.common.StoreMarkets;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.promotion.dto.AutoCouponModels.AutoCouponSaveCmd;
import ai.neargo.shop.promotion.dto.AutoCouponModels.AutoCouponVO;
import ai.neargo.shop.promotion.dto.AutoCouponTrigger;
import ai.neargo.shop.promotion.entity.EntGrant;
import ai.neargo.shop.promotion.entity.PmtAutoCouponRule;
import ai.neargo.shop.promotion.mapper.EntGrantMapper;
import ai.neargo.shop.promotion.mapper.EntTemplateMapper;
import ai.neargo.shop.promotion.mapper.PmtAutoCouponRuleMapper;
import ai.neargo.shop.promotion.service.AutoCouponService;
import ai.neargo.shop.promotion.service.CouponGrantService;
import ai.neargo.shop.spi.member.MemberQueryPort;
import ai.neargo.shop.spi.member.MemberQueryPort.DueMember;
import ai.neargo.shop.spi.member.MemberQueryPort.DueQuery;
import ai.neargo.shop.spi.member.MemberReachPort;
import ai.neargo.shop.spi.member.MemberReachPort.Notice;
import ai.neargo.shop.spi.pay.MarketPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Year;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 见 {@link AutoCouponService}（TDD-会员生日来源与自动发券 §2.3）。 */
@Service
public class AutoCouponServiceImpl implements AutoCouponService {

    private static final Logger log = LoggerFactory.getLogger(AutoCouponServiceImpl.class);
    private static final String TENANT = "MAIN";
    private static final int BATCH = 200;
    /** 一条规则一轮最多看多少会员 */
    private static final int MAX_PER_RULE = 2_000;
    /** 所有规则加起来一轮最多看多少会员 */
    private static final int MAX_PER_RUN = 10_000;
    /** 生日与复购往前补几天：漏跑、当天才填生日的也收得到 */
    private static final int CATCH_UP_DAYS = 3;
    private static final DateTimeFormatter MONTH_DAY = DateTimeFormatter.ofPattern("MM-dd");
    private static final String FEB_28 = "02-28";
    private static final String FEB_29 = "02-29";

    private final PmtAutoCouponRuleMapper rules;
    private final EntTemplateMapper templates;
    private final EntGrantMapper grants;
    private final CouponGrantService coupons;
    private final MemberQueryPort members;
    private final MemberReachPort reach;
    private final StoreMarkets markets;
    private final MarketPort marketFacts;

    public AutoCouponServiceImpl(PmtAutoCouponRuleMapper rules, EntTemplateMapper templates, EntGrantMapper grants,
                                 CouponGrantService coupons, MemberQueryPort members, MemberReachPort reach,
                                 StoreMarkets markets, MarketPort marketFacts) {
        this.rules = rules;
        this.templates = templates;
        this.grants = grants;
        this.coupons = coupons;
        this.members = members;
        this.reach = reach;
        this.markets = markets;
        this.marketFacts = marketFacts;
    }

    // ---------------------------------------------------------------- 配置

    @Override
    public List<AutoCouponVO> list(String entityNo) {
        return DataScopeContext.executeWithoutScope(() -> rules.selectList(Wrappers.<PmtAutoCouponRule>lambdaQuery()
                .eq(PmtAutoCouponRule::getEntityNo, entityNo).orderByAsc(PmtAutoCouponRule::getId)).stream()
                .map(this::vo).toList());
    }

    @Override
    @Transactional(ModuleDataSources.MEMBER_MARKETING_TX_MANAGER)
    public AutoCouponVO save(String entityNo, AutoCouponSaveCmd cmd, String operatorNo) {
        return DataScopeContext.executeWithoutScope(() -> {
            if (templates.latest(TENANT, entityNo, cmd.couponNo(), false).isEmpty()) {
                throw BizException.of(ErrorCode.NOT_FOUND);
            }
            Integer days = cmd.triggerType() == AutoCouponTrigger.BIRTHDAY ? null : cmd.days();
            PmtAutoCouponRule rule = find(entityNo, cmd.triggerType());
            if (rule == null) {
                rule = new PmtAutoCouponRule();
                rule.setRuleNo(BizKey.next(BizKey.PROMO_AUTO_COUPON));
                rule.setEntityNo(entityNo);
                rule.setTriggerType(cmd.triggerType().name());
                rule.setCouponNo(cmd.couponNo());
                rule.setIdleDays(days);
                rule.setTotalLimit(cmd.totalLimit());
                rule.setEnabled(cmd.enabled() ? 1 : 0);
                rule.setScanAfterId(0L);
                rules.insert(rule);
            } else {
                rules.update(Wrappers.<PmtAutoCouponRule>lambdaUpdate().eq(PmtAutoCouponRule::getId, rule.getId())
                        .set(PmtAutoCouponRule::getCouponNo, cmd.couponNo())
                        .set(PmtAutoCouponRule::getIdleDays, days)
                        .set(PmtAutoCouponRule::getTotalLimit, cmd.totalLimit())
                        .set(PmtAutoCouponRule::getEnabled, cmd.enabled() ? 1 : 0)
                        .set(PmtAutoCouponRule::getScanAfterId, 0L)
                        .set(PmtAutoCouponRule::getLastError, null)
                        .set(PmtAutoCouponRule::getUpdatedBy, operatorNo));
            }
            return vo(find(entityNo, cmd.triggerType()));
        });
    }

    private PmtAutoCouponRule find(String entityNo, AutoCouponTrigger trigger) {
        return rules.selectOne(Wrappers.<PmtAutoCouponRule>lambdaQuery()
                .eq(PmtAutoCouponRule::getEntityNo, entityNo)
                .eq(PmtAutoCouponRule::getTriggerType, trigger.name()));
    }

    private AutoCouponVO vo(PmtAutoCouponRule r) {
        return new AutoCouponVO(r.getRuleNo(), AutoCouponTrigger.valueOf(r.getTriggerType()), r.getCouponNo(),
                r.getIdleDays(), r.getTotalLimit(), r.getEnabled() == 1, issued(r), r.getLastError(),
                // 原因和处理时间是同一句写进去的，有原因时处理时间就是出错的时间
                r.getLastError() == null ? null : UtcTime.millis(r.getScannedAt()));
    }

    private long issued(PmtAutoCouponRule rule) {
        return grants.selectCount(Wrappers.<EntGrant>lambdaQuery().eq(EntGrant::getTenantNo, TENANT)
                .eq(EntGrant::getSourceType, EntGrant.ACTIVITY).eq(EntGrant::getSourceNo, rule.getRuleNo()));
    }

    // ---------------------------------------------------------------- 发券

    @Override
    public Progress issueDue(Set<AutoCouponTrigger> triggers, Instant now) {
        List<PmtAutoCouponRule> due = rules.selectList(Wrappers.<PmtAutoCouponRule>lambdaQuery()
                .eq(PmtAutoCouponRule::getEnabled, 1)
                .in(PmtAutoCouponRule::getTriggerType, triggers.stream().map(Enum::name).toList())
                .orderByAsc(PmtAutoCouponRule::getScannedAt, PmtAutoCouponRule::getId));
        int issued = 0;
        int failed = 0;
        int seen = 0;
        boolean more = false;
        for (PmtAutoCouponRule rule : due) {
            if (seen >= MAX_PER_RUN) {
                return new Progress(issued, failed, true);
            }
            Scan scan = new Scan(rule, now);
            try {
                scan.run();
            } catch (RuntimeException e) {
                // 一条规则出错不拦住别家的；进度停在上一批，下一轮从那里接着来
                log.error("自动发券这条规则没跑完 rule={}", rule.getRuleNo(), e);
                failed++;
            }
            issued += scan.issued;
            seen += scan.seen;
            more |= scan.more;
        }
        return new Progress(issued, failed, more);
    }

    /** 一条规则的一轮：从上次的位置扫到底，再从头扫一遍，把今天刚到点的也带上。 */
    private final class Scan {

        private final PmtAutoCouponRule rule;
        private final AutoCouponTrigger trigger;
        private final Instant now;
        /** 月日 → 那个生日所在的年份 */
        private final Map<String, Integer> birthdays;
        private int issued;
        private int seen;
        private boolean more;
        /** 这一轮最后一次发不出去的原因。后面几批发得出去也留着，不然前面没领到的人看不出来 */
        private String error;

        private Scan(PmtAutoCouponRule rule, Instant now) {
            this.rule = rule;
            this.trigger = AutoCouponTrigger.valueOf(rule.getTriggerType());
            this.now = now;
            this.birthdays = trigger == AutoCouponTrigger.BIRTHDAY ? birthdays(today()) : Map.of();
        }

        private void run() {
            long after = rule.getScanAfterId();
            boolean fromStart = after == 0;
            long left = rule.getTotalLimit() - issued(rule);
            while (left > 0) {
                if (seen >= MAX_PER_RULE) {
                    more = true;
                    return;
                }
                List<DueMember> due = members.due(query(after));
                if (due.isEmpty()) {
                    save(0);
                    if (fromStart) {
                        return;
                    }
                    fromStart = true;
                    after = 0;
                    continue;
                }
                seen += due.size();
                List<String> given = give(due, left);
                left -= given.size();
                issued += given.size();
                after = due.getLast().id();
                save(after);
                if (ErrorCode.COUPON_NOT_ACTIVE.name().equals(error)) {
                    return;     // 券停发了，后面的人也发不出，下一轮再试
                }
            }
        }

        private List<String> give(List<DueMember> due, long left) {
            Map<String, String> periods = new LinkedHashMap<>();
            due.stream().filter(m -> m.userNo() != null).forEach(m -> periods.put(m.userNo(), period(m)));
            if (periods.isEmpty()) {
                return List.of();
            }
            Map<String, String> grantNos = periods.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey,
                    p -> coupons.rewardGrantNo(rule.getRuleNo(), p.getKey(), p.getValue())));
            Set<String> had = grants.selectList(Wrappers.<EntGrant>lambdaQuery().eq(EntGrant::getTenantNo, TENANT)
                            .in(EntGrant::getGrantNo, grantNos.values())).stream()
                    .map(EntGrant::getGrantNo).collect(Collectors.toSet());
            List<String> given = new ArrayList<>();
            for (Map.Entry<String, String> p : periods.entrySet()) {
                if (given.size() == left) {
                    break;
                }
                if (had.contains(grantNos.get(p.getKey()))) {
                    continue;
                }
                try {
                    coupons.reward(p.getKey(), rule.getCouponNo(), 1, rule.getRuleNo(), p.getValue());
                    given.add(p.getKey());
                } catch (BizException refused) {
                    error = refused.errorCode().name();     // 发完了、这个人领满了：跳过他
                    if (refused.errorCode() == ErrorCode.COUPON_NOT_ACTIVE) {
                        break;
                    }
                }
            }
            if (!given.isEmpty()) {
                reach.couponNotice(rule.getEntityNo(), given, notice(trigger, rule.getEntityNo()),
                        "auto-coupon:" + grantNos.get(given.getFirst()));
            }
            return given;
        }

        private DueQuery query(long after) {
            Long to = trigger == AutoCouponTrigger.BIRTHDAY ? null
                    : now.minus(Duration.ofDays(rule.getIdleDays())).toEpochMilli();
            Long from = trigger == AutoCouponTrigger.REPURCHASE
                    ? to - Duration.ofDays(CATCH_UP_DAYS).toMillis() : null;
            return new DueQuery(rule.getEntityNo(), birthdays.keySet(), from, to, after, BATCH);
        }

        /** 周期：生日按年；另两种按上次下单，再下单才算新的一次 */
        private String period(DueMember m) {
            return trigger == AutoCouponTrigger.BIRTHDAY ? String.valueOf(birthdays.get(m.birthday()))
                    : String.valueOf(m.lastOrderAt());
        }

        private LocalDate today() {
            ZoneId zone = marketFacts.find(markets.ofEntity(rule.getEntityNo()))
                    .map(market -> ZoneId.of(market.timeZone()))
                    .orElseThrow(() -> BizException.of(ErrorCode.BAD_REQUEST));
            return now.atZone(zone).toLocalDate();
        }

        private void save(long after) {
            rules.update(Wrappers.<PmtAutoCouponRule>lambdaUpdate().eq(PmtAutoCouponRule::getId, rule.getId())
                    .set(PmtAutoCouponRule::getScanAfterId, after)
                    .set(PmtAutoCouponRule::getScannedAt, LocalDateTime.ofInstant(now, ZoneOffset.UTC))
                    .set(PmtAutoCouponRule::getLastError, error));
        }
    }

    /** 今天和往前补的几天，各是哪些月日。平年没有 2 月 29 日，那天出生的算在 2 月 28 日 */
    static Map<String, Integer> birthdays(LocalDate today) {
        Map<String, Integer> days = new HashMap<>();
        for (int back = 0; back <= CATCH_UP_DAYS; back++) {
            LocalDate day = today.minusDays(back);
            String monthDay = day.format(MONTH_DAY);
            days.put(monthDay, day.getYear());
            if (FEB_28.equals(monthDay) && !Year.isLeap(day.getYear())) {
                days.put(FEB_29, day.getYear());
            }
        }
        return days;
    }

    private Notice notice(AutoCouponTrigger trigger, String entityNo) {
        Locale locale = markets.localeOfEntity(entityNo);
        return switch (trigger) {
            case BIRTHDAY -> new Notice(Messages.get(locale, "coupon.auto.birthday.audience"),
                    Messages.get(locale, "coupon.auto.birthday.title"), Messages.get(locale, "coupon.auto.birthday.body"));
            case IDLE -> new Notice(Messages.get(locale, "coupon.auto.idle.audience"),
                    Messages.get(locale, "coupon.auto.idle.title"), Messages.get(locale, "coupon.auto.idle.body"));
            case REPURCHASE -> new Notice(Messages.get(locale, "coupon.auto.repurchase.audience"),
                    Messages.get(locale, "coupon.auto.repurchase.title"),
                    Messages.get(locale, "coupon.auto.repurchase.body"));
        };
    }
}
