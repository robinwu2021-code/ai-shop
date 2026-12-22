package ai.neargo.shop.promotion.service;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.promotion.entity.PmtEffectProjection;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.mapper.PromotionMappers.ActivityMapper;
import java.util.Set;
import ai.neargo.shop.promotion.mapper.PmtEffectProjectionMapper;
import ai.neargo.shop.spi.entitlement.ContractChecks;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Marketing effects reported by pay events. Order discounts are read from the usage ledger, not projected. */
@Service
public class MarketingEffectProjector {
    private final PmtEffectProjectionMapper effects;
    private final ActivityMapper activities;
    public MarketingEffectProjector(PmtEffectProjectionMapper effects, ActivityMapper activities) {
        this.effects = effects; this.activities=activities;
    }

    /** Pay events are validated by their subscriber against frozen core plans or read-only pay facts before this write. */
    @Transactional("transactionManager")
    public void recordPayEffect(String tenant,String eventNo,String activity,String entity,String store,String kind,
            Long amount,String currency,Long units,Instant occurredAt) {
        ContractChecks.id(tenant); ContractChecks.id(eventNo); ContractChecks.id(activity);
        ContractChecks.id(entity); ContractChecks.id(store); ContractChecks.present(occurredAt);
        ContractChecks.require(Set.of("RECHARGE","CREDITED","CONSUMED","COUPON_ISSUED","RIGHTS_USED",
                "COUPON_DISCOUNT","COUPON_RESTORED").contains(kind));
        ContractChecks.require(amount!=null || units!=null);
        ContractChecks.require(amount==null?currency==null:amount>0);
        if(amount!=null) ContractChecks.currency(currency);
        ContractChecks.require(units==null || units>0);
        DataScopeContext.executeWithoutScope(() -> {
            var head=activities.selectOne(Wrappers.<PmtActivity>lambdaQuery().eq(PmtActivity::getTenantNo,tenant)
                    .eq(PmtActivity::getActivityNo,activity).eq(PmtActivity::getEntityNo,entity));
            if(head==null) throw BizException.of(ErrorCode.NOT_FOUND);
            var row=new PmtEffectProjection(); row.setTenantNo(tenant); row.setSourceEventNo(eventNo);
            row.setActivityNo(activity); row.setEntityNo(entity); row.setStoreNo(store); row.setEffectKind(kind);
            row.setAmountMinor(amount); row.setCurrency(currency); row.setUnits(units);
            row.setOccurredAt(LocalDateTime.ofInstant(occurredAt.truncatedTo(ChronoUnit.MILLIS),ZoneOffset.UTC));
            row.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC)); row.setUpdatedAt(row.getCreatedAt());
            effects.claim(row);
            var previous=effects.lockEffect(tenant,eventNo,activity,kind);
            if(previous==null || !Objects.equals(entity,previous.getEntityNo())
                    || !Objects.equals(store,previous.getStoreNo()) || !Objects.equals(amount,previous.getAmountMinor())
                    || !Objects.equals(currency,previous.getCurrency()) || !Objects.equals(units,previous.getUnits())
                    || !Objects.equals(row.getOccurredAt(),previous.getOccurredAt())) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
            return null;
        });
    }
}
