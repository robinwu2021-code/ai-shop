package ai.neargo.shop.promotion.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.numbering.BizNumber;
import ai.neargo.shop.numbering.SequenceNumbers;
import ai.neargo.shop.promotion.dto.CouponVOs.CouponVO;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.entity.PmtInvite;
import ai.neargo.shop.promotion.mapper.PromotionMappers.ActivityMapper;
import ai.neargo.shop.promotion.mapper.PromotionMappers.InviteMapper;
import ai.neargo.shop.promotion.service.impl.FissionServiceImpl;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class LegacyCampaignNumberingTest {
    /** 裂变活动已并入 pmt_activity（P6-F），与平台活动同一种号；改活动不换号 */
    @Test
    void aFissionCampaignTakesAnActivityNumberAndKeepsItWhenEdited() {
        var campaigns = mock(ActivityMapper.class);
        var coupons = mock(CouponTemplateService.class);
        var invites = mock(InviteMapper.class);
        var numbers = mock(SequenceNumbers.class);
        when(numbers.next(BizNumber.ACTIVITY)).thenReturn("PT261225000001", "PT261225000002");
        when(coupons.find("CO")).thenReturn(Optional.of(mock(CouponVO.class)));
        when(invites.selectCount(any())).thenReturn(0L);
        when(campaigns.insert(any(PmtActivity.class))).thenAnswer(call -> {
            when(campaigns.selectOne(any())).thenReturn(call.getArgument(0));
            return 1;
        });
        var service = new FissionServiceImpl(campaigns, coupons, invites);
        service.setSequenceNumbers(numbers);

        var created = service.save(new FissionService.SaveCommand(null, "Invite", "CO", 1, 1), "OP");
        var edited = service.save(new FissionService.SaveCommand(created.fissionNo(), "Invite 2", "CO", 1, 1), "OP");

        assertEquals("PT261225000001", created.fissionNo());
        assertEquals(created.fissionNo(), created.documentNo());
        assertEquals(created.fissionNo(), edited.fissionNo());
        verify(invites, never()).insert(any(PmtInvite.class));
    }
}
