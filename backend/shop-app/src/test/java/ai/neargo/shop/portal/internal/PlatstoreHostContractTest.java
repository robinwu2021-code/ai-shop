package ai.neargo.shop.portal.internal;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import ai.neargo.commerce.api.common.*;
import ai.neargo.commerce.api.port.*;
import ai.neargo.svc.context.*;
import ai.neargo.svc.guard.*;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.*;

import javax.sql.DataSource;

class PlatstoreHostContractTest {
    @Test
    void onlySignedServiceCanReadBoundHostStore() throws Exception {
        var stores = mock(StoreDirectoryPort.class);
        var store = new StoreRef("MAIN", "S");
        when(stores.find(store))
                .thenReturn(
                        Optional.of(
                                new StoreSnapshot(
                                        store,
                                        "E",
                                        "RETAIL",
                                        StoreStatus.ACTIVE,
                                        CommerceModel.STORE_V1)));
        var controller =
                new InternalPlatstoreHostController(
                        stores,
                        null,
                        null,
                        null,
                        null,
                        null,
                        mock(DataSource.class),
                        n -> n,
                        null,
                        null,
                        null);
        String key = UUID.randomUUID().toString();
        var guard = new PlatstoreHostGuard().platstoreHostSignatures(key, "different").getFilter();
        var mvc = MockMvcBuilders.standaloneSetup(controller).addFilters(guard).build();
        String path = "/internal/platstore/host/store/find";
        byte[] body = "[{\"tenantNo\":\"MAIN\",\"storeNo\":\"S\"}]".getBytes();
        mvc.perform(post(path).contentType("application/json").content(body))
                .andExpect(status().isUnauthorized());
        for (var signedStore : List.of("S", "other")) {
            var sig =
                    SignedContextCodec.encode(
                            new SignedContext(
                                    "platstore",
                                    "SERVICE",
                                    "E",
                                    signedStore,
                                    List.of("platstore:host:store:find"),
                                    "req",
                                    System.currentTimeMillis(),
                                    "POST",
                                    path,
                                    SignedContextCodec.digest(body)));
            var response =
                    mvc.perform(
                            post(path)
                                    .header(SignedContextCodec.HEADER_CONTEXT, sig)
                                    .header(
                                            SignedContextCodec.HEADER_SIGNATURE,
                                            SignedContextCodec.sign(sig, key))
                                    .contentType("application/json")
                                    .content(body));
            if ("S".equals(signedStore))
                response.andExpect(status().isOk()).andExpect(jsonPath("$.merchantNo").value("E"));
            else response.andExpect(status().isForbidden());
        }
        verify(stores, times(1)).find(store);
    }
}
