package ai.neargo.shop.promotion.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.promotion.entity.*;
import ai.neargo.shop.promotion.mapper.PromotionMappers.*;
import ai.neargo.shop.promotion.service.OrderActivityService.Line;
import ai.neargo.shop.spi.member.MemberQueryPort;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class PosActivityQuoteTest {
    @Test void authorizedPriceBenefitUsesOnlyMatchingGoodsAndRejectsOverstatedClientDiscount() {
        var heads=mock(ActivityMapper.class);
        var quota=mock(ActivityOrderQuota.class);
        var scopes=mock(MerchantActivityScopes.class);
        var service=new ActivityPricingServiceImpl(heads,scopes,mock(MemberQueryPort.class),quota,mock(MarketingCurrency.class));
        var markets=mock(MarketPort.class);
        var merchant=mock(MerchantQueryPort.class);
        when(merchant.marketOf("E1")).thenReturn("TW");
        when(markets.find("TW")).thenReturn(Optional.of(new MarketPort.MarketBrief("TW","台灣","TWD",0,"Asia/Taipei",1,true)));
        ReflectionTestUtils.setField(service,"posMarkets",markets);
        ReflectionTestUtils.setField(service,"posMerchants",merchant);
        ReflectionTestUtils.setField(service,"snapshotJson",JsonMapper.builder().build());
        var activity=new PmtActivity();
        activity.setActivityNo("A1");activity.setEntityNo("E1");activity.setStoreNo("S1");
        activity.setOwner("MERCHANT");activity.setStatus("RUNNING");
        activity.setTriggerType("GOODS");activity.setBenefitType("PRICE");activity.setBenefitAmountMinor(60L);
        var goods=new PmtActivityGoods();goods.setScopeType("GOODS");goods.setRefNo("G1");
        when(scopes.goods(any())).thenReturn(List.of(goods));
        when(heads.selectOne(any())).thenReturn(activity);
        when(quota.reserve(any())).thenReturn(new ActivityOrderQuota.Taken("USE1",true,false));
        var cart=List.of(new Line("G1","C1",2,100),new Line("G2","C1",1,180));
        assertThatThrownBy(()->service.apply("MAIN","E1","S1","O1","SO1",null,"TWD","A1",81,cart)).isInstanceOf(BizException.class);
        assertThatThrownBy(()->service.apply("MAIN","E1","S2","O1","SO1",null,"TWD","A1",80,cart)).isInstanceOf(BizException.class);
        verifyNoInteractions(quota);
        var use=service.apply("MAIN","E1","S1","O1","SO1",null,"TWD","A1",80,cart);
        assertThat(use.weights()).containsExactly(80,0);
        var saved=ArgumentCaptor.forClass(ActivityOrderQuota.Request.class);verify(quota).reserve(saved.capture());
        assertThat(saved.getValue().versionNo()).isEqualTo(use.versionNo()).hasSize(64);
        assertThat(saved.getValue().ruleSnapshot()).contains("PRICE","G1","TWD");
        assertThat(saved.getValue().budgetMinor()).isEqualTo(80);
        assertThat(saved.getValue().mustHold()).isTrue();
    }

    /** T2.1：试算只读求值与建单扣量是同一段算法；求值不扣预算、不写使用记录 */
    @Test void evaluateGivesTheAmountApplyAcceptsWithoutTakingBudgetOrWritingUse() {
        var heads=mock(ActivityMapper.class);
        var quota=mock(ActivityOrderQuota.class);
        var scopes=mock(MerchantActivityScopes.class);
        var service=new ActivityPricingServiceImpl(heads,scopes,mock(MemberQueryPort.class),quota,mock(MarketingCurrency.class));
        var markets=mock(MarketPort.class);
        var merchant=mock(MerchantQueryPort.class);
        when(merchant.marketOf("E1")).thenReturn("TW");
        when(markets.find("TW")).thenReturn(Optional.of(new MarketPort.MarketBrief("TW","台灣","TWD",0,"Asia/Taipei",1,true)));
        ReflectionTestUtils.setField(service,"posMarkets",markets);
        ReflectionTestUtils.setField(service,"posMerchants",merchant);
        ReflectionTestUtils.setField(service,"snapshotJson",JsonMapper.builder().build());
        var activity=new PmtActivity();
        activity.setActivityNo("A1");activity.setName("第二件六折");activity.setEntityNo("E1");activity.setStoreNo("S1");
        activity.setOwner("MERCHANT");activity.setStatus("RUNNING");
        activity.setTriggerType("GOODS");activity.setBenefitType("PRICE");activity.setBenefitAmountMinor(60L);
        var goods=new PmtActivityGoods();goods.setScopeType("GOODS");goods.setRefNo("G1");
        when(scopes.goods(any())).thenReturn(List.of(goods));
        when(heads.selectOne(any())).thenReturn(activity);
        when(quota.reserve(any())).thenReturn(new ActivityOrderQuota.Taken("USE1",true,false));
        var cart=List.of(new Line("G1","C1",2,100),new Line("G2","C1",1,180));

        var offer=service.evaluate("MAIN","E1","S1",null,"TWD","A1",cart);

        assertThat(offer.amountMinor()).isEqualTo(80);
        assertThat(offer.weights()).containsExactly(80,0);
        assertThat(offer.orderOffer()).isFalse();
        assertThat(offer.name()).isEqualTo("第二件六折");
        assertThat(service.evaluate("MAIN","E1","S2",null,"TWD","A1",cart)).isNull();
        verifyNoInteractions(quota);
        // 试算给的金额，建单原样带去扣量就能过；规则没变，两边说的是同一版
        var use=service.apply("MAIN","E1","S1","O1","SO1",null,"TWD","A1",offer.amountMinor(),cart);
        assertThat(use.weights()).containsExactly(offer.weights());
        assertThat(offer.versionNo()).isEqualTo(use.versionNo());
    }
}
