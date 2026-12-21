package ai.neargo.shop.invoice.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.invoice.dto.InvoiceDtos.StoreItemVO;
import ai.neargo.shop.invoice.service.InvoiceStoreSetupService;
import ai.neargo.shop.spi.invoice.InvoicePort;
import java.util.List;
import org.junit.jupiter.api.Test;

class InvoicePresetPortTest {
    @Test
    void firstEnabledItemIsScopedToStore() {
        var stores = mock(InvoiceStoreSetupService.class);
        var port = new InvoicePortImpl(null, stores, null);
        var scope = new InvoicePort.Scope("MAIN", "M", "ST1", "U");
        when(stores.items(scope)).thenReturn(List.of(
                new StoreItemVO("I0", "已停用", "TAXABLE", 0, false),
                new StoreItemVO("I1", "書籍", "EXEMPT", 1, true),
                new StoreItemVO("I2", "飲料", "TAXABLE", 2, true)));
        assertThat(port.defaultStoreItem(scope)).contains(new InvoicePort.StoreItem("I1", "書籍", "EXEMPT", true));
        assertThat(port.defaultStoreItem(new InvoicePort.Scope("MAIN", "M", "ST2", "U"))).isEmpty();
    }
}
