package ai.neargo.shop.marketing;

import ai.neargo.shop.marketing.attribution.*;
import ai.neargo.shop.marketing.attribution.impl.FissionServiceImpl;
import ai.neargo.shop.marketing.attribution.mapper.AttributionMappers.*;
import ai.neargo.shop.promotion.service.CouponTemplateService;
import ai.neargo.shop.numbering.*;
import ai.neargo.shop.numbering.store.DocumentNumberCoordinator;
import ai.neargo.shop.numbering.CoreMarketingDocumentNumbers;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.function.Supplier;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LegacyCampaignNumberingTest {
    private final DocumentNumberCoordinator coordinator = mock(DocumentNumberCoordinator.class);
    private final Map<DocumentSource,String> committed = new HashMap<>();
    @SuppressWarnings("unchecked") private CoreMarketingDocumentNumbers numbers() {
        when(coordinator.transaction(anyMap(), any())).thenAnswer(call -> ((Supplier<?>) call.getArgument(1)).get());
        when(coordinator.bind(any(), any())).thenAnswer(call -> {
            DocumentType type=call.getArgument(0); DocumentSource source=call.getArgument(1);
            return committed.computeIfAbsent(source, ignored -> type.prefix()+"20261020"+String.format("%06d", committed.size()+1));
        });
        when(coordinator.findAll(any(), anyCollection())).thenAnswer(call -> {
            Map<DocumentSource,String> result=new HashMap<>();
            for(DocumentSource source : (Collection<DocumentSource>)call.getArgument(1))
                if(committed.containsKey(source))result.put(source,committed.get(source));
            return result;
        });
        return new CoreMarketingDocumentNumbers(coordinator);
    }
    @Test void invitationCampaignHasItsOwnSourceNamespaceWithoutNumberingInvitationRows() {
        var campaigns=mock(ai.neargo.shop.promotion.mapper.PromotionMappers.ActivityMapper.class);var coupons=mock(CouponTemplateService.class);var invites=mock(ai.neargo.shop.promotion.mapper.PromotionMappers.InviteMapper.class);
        when(coupons.find("CO")).thenReturn(Optional.of(mock(ai.neargo.shop.promotion.dto.CouponVOs.CouponVO.class)));when(campaigns.insert(any(ai.neargo.shop.promotion.entity.PmtActivity.class))).thenReturn(1);when(invites.selectCount(any())).thenReturn(0L);
        var service=new FissionServiceImpl(campaigns,coupons,invites);service.setDocumentNumbers(numbers());
        var created=service.save(new FissionService.SaveCommand(null,"Invite","CO",1,1),"OP");
        assertTrue(created.documentNo().startsWith("PT"));
        // 裂变活动已并入 pmt_activity（P6-F），与平台活动同一个编号来源
        assertTrue(committed.containsKey(new DocumentSource("MAIN","PMT","pmt_activity",created.fissionNo())));
        verify(invites,never()).insert(any(ai.neargo.shop.promotion.entity.PmtInvite.class));
    }

}
