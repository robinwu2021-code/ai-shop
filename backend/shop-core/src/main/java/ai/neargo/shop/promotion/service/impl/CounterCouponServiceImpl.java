package ai.neargo.shop.promotion.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.promotion.dto.CouponVOs.CounterCouponVO;
import ai.neargo.shop.promotion.dto.CouponVOs.CounterCouponUse;
import ai.neargo.shop.promotion.entity.EntInstance;
import ai.neargo.shop.promotion.entity.EntTemplate;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.entity.PmtCoupon;
import ai.neargo.shop.promotion.mapper.EntInstanceMapper;
import ai.neargo.shop.promotion.service.CounterCouponService;
import ai.neargo.shop.spi.member.PosSaleMemberPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/** 见 {@link CounterCouponService}。会话是商家、券按顾客存，所以绕开数据域、显式带主体和持有人。 */
@Service
public class CounterCouponServiceImpl implements CounterCouponService {

    private static final String TENANT = "MAIN";

    private final EntInstanceMapper instances;
    private final PosSaleMemberPort members;
    private final ObjectMapper json;
    private final CouponBenefitTexts benefitTexts;

    public CounterCouponServiceImpl(EntInstanceMapper instances, PosSaleMemberPort members, ObjectMapper json,
            CouponBenefitTexts benefitTexts) {
        this.instances = instances;
        this.members = members;
        this.json = json;
        this.benefitTexts = benefitTexts;
    }

    @Override
    public List<CounterCouponVO> usable(String entityNo, String storeNo, String memberNo) {
        LocalDateTime now = UtcTime.now();
        return DataScopeContext.executeWithoutScope(() -> {
            String userNo = members.userOf(TENANT, entityNo, storeNo, memberNo);
            // 券都发在顾客账号上，没有账号的会员手里没有券
            if (userNo == null) return List.of();
            return instances.selectList(Wrappers.<EntInstance>lambdaQuery()
                            .eq(EntInstance::getTenantNo, TENANT)
                            .eq(EntInstance::getUserNo, userNo)
                            .in(EntInstance::getEntityNo, entityNo, PmtActivity.PLATFORM_ENTITY)
                            .in(EntInstance::getKind, EntTemplate.ORDER_COUPON, EntTemplate.STORE_EXCHANGE,
                                    EntTemplate.PAID_CARD)
                            .eq(EntInstance::getStatus, EntInstance.ACTIVE)
                            .orderByAsc(EntInstance::getEffectiveUntil).orderByAsc(EntInstance::getId))
                    .stream().filter(i -> i.usableAt(now)).map(i -> view(i, storeNo)).filter(Objects::nonNull).toList();
        });
    }

    /** @return 这家店用不了的为 null */
    private CounterCouponVO view(EntInstance i, String storeNo) {
        CouponRule r = json.readValue(i.getRuleSnapshot(), CouponRule.class);
        if (!r.storeNos().isEmpty() && !r.storeNos().contains(storeNo)) {
            return null;
        }
        CounterCouponUse use;
        if (r.payable()) {
            use = CounterCouponUse.ORDER_DISCOUNT;
        } else if (PmtCoupon.REDEEM_STORE_CODE.equals(r.redeemMode())) {
            use = EntTemplate.PAID_CARD.equals(i.getKind()) || i.getTotalUnits() > 1
                    ? CounterCouponUse.TIMES_CARD : CounterCouponUse.STORE_EXCHANGE;
        } else {
            return null;    // 包邮等只在线上下单时有用
        }
        return new CounterCouponVO(use,
                // 到店券的券号里就是核销码。码要由顾客出示，这里不给
                use == CounterCouponUse.ORDER_DISCOUNT ? i.getInstanceNo() : null,
                r.templateNo(), r.title(), benefitTexts.of(r), r.benefitMode(), r.benefitValue(),
                r.benefitCapMinor(), r.minAmountMinor(), r.currency(), i.getTotalUnits(),
                i.getRemainingUnits() - i.getReservedUnits(),
                i.getEffectiveUntil().toInstant(ZoneOffset.UTC).toEpochMilli());
    }
}
