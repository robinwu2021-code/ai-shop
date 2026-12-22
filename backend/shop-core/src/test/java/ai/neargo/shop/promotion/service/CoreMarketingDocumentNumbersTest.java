package ai.neargo.shop.promotion.service;

import ai.neargo.shop.numbering.CoreMarketingDocumentNumbers;
import ai.neargo.shop.numbering.*;
import ai.neargo.shop.numbering.store.DocumentNumberCoordinator;
import ai.neargo.shop.promotion.entity.EntTemplate;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CoreMarketingDocumentNumbersTest {
    @Test void batchReadReturnsOnlyPersistedNumbersAndLeavesHistoricalRowsEmpty() {
        var coordinator = mock(DocumentNumberCoordinator.class);
        var numbers = new CoreMarketingDocumentNumbers(coordinator);
        EntTemplate first = row("same");
        EntTemplate history = row("old");
        var source = new DocumentSource("MAIN", "PMT", "ent_template", "same");
        when(coordinator.findAll(eq(DocumentType.MARKETING_COUPON_TEMPLATE), anyCollection()))
                .thenReturn(Map.of(source, "PC20261020000001"));
        var result = numbers.load(DocumentType.MARKETING_COUPON_TEMPLATE, "PMT", "ent_template",
                List.of(first, history), EntTemplate::getTemplateNo, EntTemplate::setDocumentNo);
        assertEquals("PC20261020000001", result.getFirst().getDocumentNo());
        assertNull(result.getLast().getDocumentNo());
        verify(coordinator, times(1)).findAll(eq(DocumentType.MARKETING_COUPON_TEMPLATE), anyCollection());
        verifyNoMoreInteractions(coordinator);
    }
    @Test void successfulInsertBindsAfterPersistenceAndKeepsInternalKey() {
        var coordinator = mock(DocumentNumberCoordinator.class);
        var numbers = new CoreMarketingDocumentNumbers(coordinator);
        var coupon = row("internal-key");
        var stage = new AtomicInteger();
        var source = new DocumentSource("MAIN", "PMT", "ent_template", "internal-key");
        when(coordinator.bind(DocumentType.MARKETING_COUPON_TEMPLATE, source)).thenAnswer(call -> {
            assertEquals(1, stage.get());
            return "PC20261020000002";
        });
        int changed = numbers.bind(DocumentType.MARKETING_COUPON_TEMPLATE, "PMT", "ent_template",
                coupon, coupon.getTemplateNo(), r -> { stage.incrementAndGet(); return 1; }, EntTemplate::setDocumentNo);
        assertEquals(1, changed);
        assertEquals("internal-key", coupon.getTemplateNo());
        assertEquals("PC20261020000002", coupon.getDocumentNo());
    }
    @Test void rejectedInsertNeverCreatesMapping() {
        var coordinator = mock(DocumentNumberCoordinator.class);
        var numbers = new CoreMarketingDocumentNumbers(coordinator);
        var coupon = row("rejected");
        assertEquals(0, numbers.bind(DocumentType.MARKETING_COUPON_TEMPLATE, "PMT", "ent_template",
                coupon, coupon.getTemplateNo(), r -> 0, EntTemplate::setDocumentNo));
        assertNull(coupon.getDocumentNo());
        verifyNoInteractions(coordinator);
    }
    private EntTemplate row(String key) {
        var row = new EntTemplate(); row.setTenantNo("MAIN"); row.setTemplateNo(key); return row;
    }
}
