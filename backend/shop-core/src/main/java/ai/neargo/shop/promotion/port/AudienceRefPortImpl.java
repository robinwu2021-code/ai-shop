package ai.neargo.shop.promotion.port;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.entity.PmtActivityAudience;
import ai.neargo.shop.promotion.entity.PmtCoupon;
import ai.neargo.shop.promotion.entity.PmtCouponIssue;
import ai.neargo.shop.promotion.mapper.PromotionMappers.ActivityMapper;
import ai.neargo.shop.promotion.mapper.PromotionMappers.CouponIssueMapper;
import ai.neargo.shop.promotion.mapper.PromotionMappers.CouponMapper;
import ai.neargo.shop.promotion.service.impl.MerchantActivityScopes;
import ai.neargo.shop.spi.marketing.AudienceRefPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 标签 / 人群被谁引用（{@link AudienceRefPort}）。
 *
 * <p>绕开数据域读写，<b>每条查询都显式带 entity_no</b>：营销表的数据域维度与会员域不同，
 * 不绕开的话从会员页进来的这一次查询会查出空 —— 于是「0 处在用」，停用确认框不弹，
 * 而那正是这个接口存在的理由。与 {@code ActivityServiceImpl#list} 同一写法。
 */
@Component
public class AudienceRefPortImpl implements AudienceRefPort {

    /** 发券记录只列最近这么多条：人群详情页要的是「用过」，不是完整账本 */
    private static final int ISSUE_LIMIT = 20;

    /** 商家活动的人群按当前发布版本读，改人群就发布一版（TDD-会员营销库收敛 P6-R2） */
    private final MerchantActivityScopes scopes;
    private final ActivityMapper activityMapper;
    private final CouponIssueMapper issueMapper;
    private final CouponMapper couponMapper;

    public AudienceRefPortImpl(MerchantActivityScopes scopes, ActivityMapper activityMapper,
                               CouponIssueMapper issueMapper, CouponMapper couponMapper) {
        this.scopes = scopes;
        this.activityMapper = activityMapper;
        this.issueMapper = issueMapper;
        this.couponMapper = couponMapper;
    }

    @Override
    public List<AudienceRef> activitiesUsing(String entityNo, String type, String value) {
        return DataScopeContext.executeWithoutScope(() -> {
            Set<String> activityNos = scopes.audienceReferencing(entityNo, type, value)
                    .stream().map(PmtActivityAudience::getActivityNo).collect(Collectors.toSet());
            if (activityNos.isEmpty()) {
                return List.of();
            }
            return activityMapper.selectList(Wrappers.<PmtActivity>lambdaQuery()
                            .eq(PmtActivity::getEntityNo, entityNo)
                            .in(PmtActivity::getActivityNo, activityNos)
                            .ne(PmtActivity::getStatus, PmtActivity.ENDED)
                            .isNull(PmtActivity::getArchivedAt)
                            .orderByDesc(PmtActivity::getId))
                    .stream()
                    .map(a -> new AudienceRef(AudienceRef.ACTIVITY, a.getActivityNo(), a.getName(),
                            a.getStatus(), null))
                    .toList();
        });
    }

    @Override
    public List<AudienceRef> couponIssuesUsing(String entityNo, String segmentNo) {
        return DataScopeContext.executeWithoutScope(() -> {
            List<PmtCouponIssue> issues = issueMapper.selectList(Wrappers.<PmtCouponIssue>lambdaQuery()
                    .eq(PmtCouponIssue::getEntityNo, entityNo)
                    .eq(PmtCouponIssue::getSegmentNo, segmentNo)
                    .orderByDesc(PmtCouponIssue::getIssuedAt)
                    .last("limit " + ISSUE_LIMIT));
            if (issues.isEmpty()) {
                return List.of();
            }
            Map<String, String> titles = new HashMap<>();
            couponMapper.selectList(Wrappers.<PmtCoupon>lambdaQuery()
                            .eq(PmtCoupon::getEntityNo, entityNo)
                            .in(PmtCoupon::getCouponNo, issues.stream().map(PmtCouponIssue::getCouponNo)
                                    .collect(Collectors.toSet())))
                    .forEach(c -> titles.putIfAbsent(c.getCouponNo(), c.getTitle()));
            Function<PmtCouponIssue, AudienceRef> ref = i -> new AudienceRef(AudienceRef.COUPON_ISSUE,
                    i.getIssueNo(), titles.get(i.getCouponNo()), null, i.getIssuedAt());
            return issues.stream().map(ref).toList();
        });
    }

    /**
     * 合并标签：当前版本人群里引用了源标签的商家活动，各发布一版改指目标标签（两个标签都在就去掉源那一项）。
     * 旧版本行不动——已经按旧人群算过价的订单仍对得上当时那一版。返回改动的人群项数。
     */
    @Override
    public int retargetTag(String entityNo, String fromTagNo, String toTagNo) {
        return DataScopeContext.executeWithoutScope(() -> {
            List<PmtActivityAudience> hits = scopes.audienceReferencing(entityNo, PmtActivityAudience.TAG, fromTagNo);
            Set<String> activityNos = new LinkedHashSet<>();
            hits.forEach(h -> activityNos.add(h.getActivityNo()));
            for (String activityNo : activityNos) {
                PmtActivity head = activityMapper.selectOne(Wrappers.<PmtActivity>lambdaQuery()
                        .eq(PmtActivity::getEntityNo, entityNo).eq(PmtActivity::getActivityNo, activityNo));
                if (head == null) {
                    continue;
                }
                List<PmtActivityAudience> current = scopes.audience(List.of(activityNo));
                boolean hasTarget = current.stream().anyMatch(r -> PmtActivityAudience.TAG.equals(r.getAudienceType())
                        && toTagNo.equals(r.getAudienceValue()));
                List<PmtActivityAudience> next = new ArrayList<>();
                for (PmtActivityAudience r : current) {
                    if (PmtActivityAudience.TAG.equals(r.getAudienceType()) && fromTagNo.equals(r.getAudienceValue())) {
                        if (hasTarget) {
                            continue;
                        }
                        r.setAudienceValue(toTagNo);
                    }
                    next.add(r);
                }
                head.setCurrentVersionNo(scopes.publish(head, scopes.goods(List.of(activityNo)), next,
                        scopes.rules(activityNo), "SYSTEM"));
                if (activityMapper.updateById(head) != 1) {
                    throw new IllegalStateException("活动 " + activityNo + " 的当前版本没写进库");
                }
            }
            return hits.size();
        });
    }
}
