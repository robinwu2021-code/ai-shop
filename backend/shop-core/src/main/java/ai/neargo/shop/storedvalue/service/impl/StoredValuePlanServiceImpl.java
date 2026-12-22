package ai.neargo.shop.storedvalue.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.storedvalue.dto.StoredValuePlanVOs.PlanListVO;
import ai.neargo.shop.storedvalue.dto.StoredValuePlanVOs.PlanVO;
import ai.neargo.shop.storedvalue.entity.SvPlan;
import ai.neargo.shop.storedvalue.mapper.StoredValueMappers.PlanMapper;
import ai.neargo.shop.storedvalue.service.StoredValueCurrency;
import ai.neargo.shop.storedvalue.service.StoredValuePlanService;
import ai.neargo.shop.storedvalue.service.StoredValueSettings;
import ai.neargo.shop.storedvalue.service.StoredValueTimes;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import org.springframework.stereotype.Service;

/** 会话按商家账号圈数据，而方案按主体和门店登记，所以都显式带主体、门店并绕开数据域。 */
@Service
public class StoredValuePlanServiceImpl implements StoredValuePlanService {

    private static final String TENANT = "MAIN";
    /** 一家店用不了这么多，挡住误操作即可 */
    private static final int LIST_LIMIT = 100;

    private final PlanMapper plans;
    private final StoredValueCurrency currencies;
    private final StoredValueSettings settings;

    public StoredValuePlanServiceImpl(PlanMapper plans, StoredValueCurrency currencies, StoredValueSettings settings) {
        this.plans = plans;
        this.currencies = currencies;
        this.settings = settings;
    }

    @Override
    public PlanListVO list(String entityNo, String storeNo) {
        var money = currencies.of(storeNo);
        List<PlanVO> rows = DataScopeContext.executeWithoutScope(() -> plans.selectList(ofStore(entityNo, storeNo)
                .orderByAsc(SvPlan::getStatus).orderByAsc(SvPlan::getPaidAmountMinor).orderByAsc(SvPlan::getId)
                .last("LIMIT " + LIST_LIMIT))).stream().map(StoredValuePlanServiceImpl::view).toList();
        return new PlanListVO(settings.rechargeEnabled(), settings.paymentEnabled(), money.currency(), money.scale(),
                rows);
    }

    @Override
    public PlanVO get(String entityNo, String storeNo, String planNo) {
        return view(require(entityNo, storeNo, planNo));
    }

    @Override
    public PlanVO create(CreateCmd cmd) {
        var money = currencies.of(cmd.storeNo());
        // 只有收进来的钱要整元；赠金跟着一起，免得余额里出现花不掉的零头
        money.requireWhole(cmd.principalMinor());
        money.requireWhole(cmd.bonusMinor());
        LocalDateTime now = StoredValueTimes.now();
        SvPlan p = new SvPlan();
        p.setTenantNo(TENANT);
        p.setTemplateNo(BizKey.next(BizKey.STORED_VALUE_PLAN));
        p.setVersionNo(p.getTemplateNo());
        p.setStatus(SvPlan.ACTIVE);
        p.setEffectiveFrom(now);
        p.setKind(SvPlan.KIND);
        p.setEntityNo(cmd.entityNo());
        p.setStoreNo(cmd.storeNo());
        p.setTitle(cmd.title().trim());
        p.setFunder("MERCHANT");
        p.setCurrency(money.currency());
        p.setBenefitMode(SvPlan.KIND);
        p.setBenefitValue(0L);
        p.setPaidAmountMinor(cmd.principalMinor());
        p.setBonusAmountMinor(cmd.bonusMinor());
        p.setReviewStatus("NONE");
        p.setPublishedBy(cmd.operatorNo());
        p.setPublishedAt(now);
        p.setCreatedAt(LocalDateTime.now());
        DataScopeContext.executeWithoutScope(() -> plans.insert(p));
        return view(p);
    }

    @Override
    public PlanVO changeStatus(String entityNo, String storeNo, String planNo, boolean active) {
        SvPlan p = require(entityNo, storeNo, planNo);
        String to = active ? SvPlan.ACTIVE : SvPlan.DISABLED;
        if (to.equals(p.getStatus())) return view(p);
        DataScopeContext.executeWithoutScope(() -> plans.update(Wrappers.<SvPlan>lambdaUpdate()
                .eq(SvPlan::getId, p.getId()).set(SvPlan::getStatus, to)
                .set(SvPlan::getUpdatedAt, LocalDateTime.now())));
        p.setStatus(to);
        return view(p);
    }

    @Override
    public SvPlan requireActive(String entityNo, String storeNo, String planNo) {
        SvPlan p = require(entityNo, storeNo, planNo);
        if (!SvPlan.ACTIVE.equals(p.getStatus())) throw BizException.of(ErrorCode.SV_PLAN_UNAVAILABLE);
        return p;
    }

    private SvPlan require(String entityNo, String storeNo, String planNo) {
        SvPlan p = DataScopeContext.executeWithoutScope(() -> plans.selectOne(ofStore(entityNo, storeNo)
                .eq(SvPlan::getTemplateNo, planNo).last("LIMIT 1")));
        if (p == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return p;
    }

    private static LambdaQueryWrapper<SvPlan> ofStore(String entityNo, String storeNo) {
        return Wrappers.<SvPlan>lambdaQuery().eq(SvPlan::getTenantNo, TENANT).eq(SvPlan::getKind, SvPlan.KIND)
                .eq(SvPlan::getEntityNo, entityNo).eq(SvPlan::getStoreNo, storeNo).isNull(SvPlan::getActivityNo);
    }

    private static PlanVO view(SvPlan p) {
        return new PlanVO(p.getTemplateNo(), p.getTitle(), p.getPaidAmountMinor(), p.getBonusAmountMinor(),
                p.getCurrency(), p.getStatus(), p.getCreatedAt() == null ? null
                : p.getCreatedAt().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli());
    }
}
