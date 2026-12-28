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

    @Test
    void paidStoreActivationRequiresTheSignedStoreToBeTheOneActivated()
            throws Exception {
        var activation = mock(PaidStoreActivationPort.class);
        var controller =
                new InternalPlatstoreHostController(
                        null, null, null, null, null, activation, mock(DataSource.class), null);
        String key = UUID.randomUUID().toString();
        var mvc =
                MockMvcBuilders.standaloneSetup(controller)
                        .addFilters(
                                new PlatstoreHostGuard()
                                        .platstoreHostSignatures(key, "different")
                                        .getFilter())
                        .build();
        String path = "/internal/platstore/host/paid-store/activate";
        byte[] body =
                tools.jackson.databind.json.JsonMapper.builder()
                        .build()
                        .writeValueAsBytes(List.of(new StoreRef("MAIN", "S"), "E", "PO", 10, 11));
        var encoded =
                SignedContextCodec.encode(
                        new SignedContext(
                                "platstore",
                                "SERVICE",
                                null,
                                null,
                                List.of("platstore:host:paid-store:activate"),
                                "req",
                                System.currentTimeMillis(),
                                "POST",
                                path,
                                SignedContextCodec.digest(body)));
        mvc.perform(
                        post(path)
                                .header(SignedContextCodec.HEADER_CONTEXT, encoded)
                                .header(
                                        SignedContextCodec.HEADER_SIGNATURE,
                                        SignedContextCodec.sign(encoded, key))
                                .contentType("application/json")
                                .content(body))
                .andExpect(status().isForbidden());
        verifyNoInteractions(activation);
    }
    @Test
    void onlyDefiniteLedgerRefusalsReturn422() throws Exception {
        var ledger = mock(OfflineCollectionPort.class);
        doThrow(new IllegalArgumentException("OFFLINE_PAYOUT_AMOUNT_MISMATCH"))
                .doThrow(new IllegalArgumentException("unknown"))
                .doThrow(new IllegalStateException("unavailable"))
                .when(ledger).payout(any());
        var controller = new InternalPlatstoreHostController(
                null, ledger, null, null, null, null, mock(DataSource.class), null);
        String key = UUID.randomUUID().toString();
        var guard = new PlatstoreHostGuard().platstoreHostSignatures(key, "different").getFilter();
        var mvc = MockMvcBuilders.standaloneSetup(controller).addFilters(guard).build();
        String path = "/internal/platstore/host/collection/payout";
        byte[] body = "[{\"tenantNo\":\"MAIN\",\"orderNo\":\"O\"}]".getBytes();
        for (int expected : List.of(422, 503, 503)) {
            var encoded = SignedContextCodec.encode(new SignedContext(
                    "platstore", "SERVICE", "E", "S", List.of("platstore:host:collection:payout"),
                    UUID.randomUUID().toString(), System.currentTimeMillis(), "POST", path,
                    SignedContextCodec.digest(body)));
            var response = mvc.perform(post(path)
                    .header(SignedContextCodec.HEADER_CONTEXT, encoded)
                    .header(SignedContextCodec.HEADER_SIGNATURE, SignedContextCodec.sign(encoded, key))
                    .contentType("application/json").content(body)).andExpect(status().is(expected));
            if (expected == 422)
                response.andExpect(header().string("X-Platstore-Refusal", "OFFLINE_PAYOUT_AMOUNT_MISMATCH"));
            else response.andExpect(header().doesNotExist("X-Platstore-Refusal"));
        }
    }
}
