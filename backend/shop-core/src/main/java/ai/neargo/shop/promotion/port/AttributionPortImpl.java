package ai.neargo.shop.promotion.port;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.promotion.dto.AttributionVO;
import ai.neargo.shop.promotion.entity.EntUsage;
import ai.neargo.shop.promotion.entity.MktAttribution;
import ai.neargo.shop.promotion.entity.MktAttributionLog;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.entity.PmtInvite;
import ai.neargo.shop.promotion.mapper.AttributionMappers.AttributionLogMapper;
import ai.neargo.shop.promotion.mapper.EntUsageMapper;
import ai.neargo.shop.promotion.mapper.PromotionMappers.ActivityMapper;
import ai.neargo.shop.promotion.mapper.PromotionMappers.InviteMapper;
import ai.neargo.shop.promotion.service.AttributionService;
import ai.neargo.shop.promotion.service.FissionInviteService;
import ai.neargo.shop.spi.marketing.AttributionPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * {@link AttributionPort} 实现（M6a 起为**真实实现**，此前是恒返回 PLATFORM 的占位，R4）。
 *
 * <p>下单时被 trade 调用，把 {@code trafficSource} **固化进子订单** —— 之后无论用户
 * 再扫谁的码，这一单的费率档都不变（TDD-backend §7.4）。
 */
@Component
public class AttributionPortImpl implements AttributionPort {

    private final AttributionService attributionService;
    private final FissionInviteService fissionInviteService;
    private final AttributionLogMapper logMapper;
    private final InviteMapper invites;
    private final ActivityMapper activities;
    private final EntUsageMapper usages;

    public AttributionPortImpl(
            AttributionService attributionService,
            FissionInviteService fissionInviteService,
            AttributionLogMapper logMapper,
            InviteMapper invites, ActivityMapper activities, EntUsageMapper usages) {
        this.attributionService = attributionService;
        this.fissionInviteService = fissionInviteService;
        this.logMapper = logMapper;
        this.invites = invites;
        this.activities = activities;
        this.usages = usages;
    }

    /**
     * 首单回填。**吞掉异常**：这是统计口径，不是交易的一部分 ——
     * 让一次营销统计失败去回滚一笔已经收了钱的订单，代价方向完全反了。
     */
    @Override
    public void onFirstOrder(String userNo, String orderNo) {
        try {
            fissionInviteService.onFirstOrder(userNo, orderNo);
        } catch (RuntimeException e) {
            LoggerFactory.getLogger(AttributionPortImpl.class)
                    .warn("[裂变] 首单回填失败 user={} order={}：{}", userNo, orderNo, e.toString());
        }
    }

    @Override
    public String attributedMerchant(String userNo) {
        return attributedMerchants(userNo).stream().findFirst().orElse(null);
    }

    @Override
    public List<String> attributedMerchants(String userNo) {
        return attributionService.currentAll(userNo).stream()
                .map(AttributionVO::merchantNo).filter(Objects::nonNull).toList();
    }

    @Override
    public String resolveTrafficSource(String userNo, String merchantNo) {
        // **必须是「归属到这家店」才算自带客流**：只归属 A 店的用户在 B 店下单时，
        // 对 B 店而言这是平台带来的客户，不能让 B 店蹭 A 店的零佣金档
        var current = attributionService.current(userNo, merchantNo);
        return current == null ? PLATFORM : current.trafficSource();
    }

    @Override
    public Acquisition acquiredBy(String userNo, String entityNo, String storeOrderNo) {
        // 顾客的会话按 SELF 过滤，这几张表按主体登记
        return DataScopeContext.executeWithoutScope(() -> {
            PmtInvite invite = invites.selectOne(Wrappers.<PmtInvite>lambdaQuery()
                    .eq(PmtInvite::getInviteeUserNo, userNo).ne(PmtInvite::getStatus, PmtInvite.INVALID)
                    .eq(PmtInvite::getRewardOn, PmtInvite.REWARD_ON_FIRST_PAID)
                    .and(first -> first.isNull(PmtInvite::getFirstPaidOrderNo)
                            .or().eq(PmtInvite::getFirstPaidOrderNo, storeOrderNo))
                    .orderByDesc(PmtInvite::getId).last("LIMIT 1"));
            if (invite != null) {
                PmtActivity activity = activities.selectOne(Wrappers.<PmtActivity>lambdaQuery()
                        .eq(PmtActivity::getActivityNo, invite.getActivityNo()).last("LIMIT 1"));
                return new Acquisition(invite.getInviterUserNo(), Acquisition.CUSTOMER, invite.getActivityNo(),
                        activity == null ? null : activity.getName());
            }
            AttributionVO attribution = attributionService.current(userNo, entityNo);
            String inviter = attribution != null && MktAttribution.INVITER.equals(attribution.source())
                    ? attribution.inviterNo() : null;
            // 他在这家店还没有别的单，查到的就是这一单用的活动
            EntUsage used = usages.selectOne(Wrappers.<EntUsage>lambdaQuery()
                    .eq(EntUsage::getUserNo, userNo).eq(EntUsage::getEntityNo, entityNo)
                    .eq(EntUsage::getPromoType, EntUsage.ACTIVITY).eq(EntUsage::getUsageType, EntUsage.USE)
                    .ne(EntUsage::getStatus, EntUsage.REVERTED).orderByDesc(EntUsage::getId).last("LIMIT 1"));
            return new Acquisition(inviter, null, used == null ? null : used.getActivityNo(),
                    used == null ? null : used.getTitle());
        });
    }

    @Override
    public List<StoreCodeFunnel> storeCodeFunnels(long from, long to) {
        var w = Wrappers.<MktAttributionLog>query()
                .select("entity_no AS entityNo", "store_no AS storeNo",
                        "COUNT(DISTINCT user_no) AS enterUsers",
                        // CREATED = 此前在这个主体下没有有效归属。**不等于平台新注册**
                        "COUNT(DISTINCT CASE WHEN decision = 'CREATED' THEN user_no END) AS registerUsers",
                        "COUNT(DISTINCT CASE WHEN order_no IS NOT NULL THEN user_no END) AS firstOrderUsers")
                .eq("source", MktAttribution.STORE_CODE)
                .between("at", UtcTime.of(from), UtcTime.of(to))
                .groupBy("entity_no", "store_no");
        List<StoreCodeFunnel> out = new ArrayList<>();
        for (Map<String, Object> r : logMapper.selectMaps(w)) {
            String entityNo = str(r, "entityNo");
            if (entityNo == null) {
                continue;   // 归因到邀请人/渠道的行没有主体号，不属于任何一家店
            }
            out.add(new StoreCodeFunnel(entityNo, str(r, "storeNo"),
                    num(r, "enterUsers"), num(r, "registerUsers"), num(r, "firstOrderUsers")));
        }
        return out;
    }

    /**
     * {@code selectMaps} 的键**大小写随数据库而变**：H2 把 {@code AS entityNo}
     * 原样折成全小写 {@code entityno}，MariaDB 则保留写法。
     *
     * <p>所以这里**忽略大小写取值**，不是「试一次原样再试一次大写」——
     * 那样写在 H2 上会取到 null，而后果不是报错：
     * 看板照常返回一行，只是 {@code merchantNo} 与 {@code merchantName} 都是 null，
     * 数字还都是对的。这一条正是这么被抓出来的。
     */
    private static Object cell(Map<String, Object> row, String key) {
        Object v = row.get(key);
        if (v != null) {
            return v;
        }
        for (Map.Entry<String, Object> e : row.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(key)) {
                return e.getValue();
            }
        }
        return null;
    }

    private static String str(Map<String, Object> row, String key) {
        Object v = cell(row, key);
        return v == null ? null : String.valueOf(v);
    }

    private static long num(Map<String, Object> row, String key) {
        return cell(row, key) instanceof Number n ? n.longValue() : 0L;
    }
}
