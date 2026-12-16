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

    @Test
    void paidStoreActivationRejectsAnOrderFromAnotherStoreEvenForBackgroundDelivery()
            throws Exception {
        var uow = mock(ai.neargo.commerce.core.spi.CommerceUnitOfWork.class);
        when(uow.required(any()))
                .thenAnswer(inv -> ((java.util.function.Supplier<?>) inv.getArgument(0)).get());
        var orders = mock(ai.neargo.commerce.core.fulfillment.FulfillmentRepository.class);
        var activation = mock(PaidStoreActivationPort.class);
        when(orders.locate("MAIN", "PO"))
                .thenReturn(
                        Optional.of(
                                new ai.neargo.commerce.core.fulfillment.FulfillmentRepository
                                        .Location(new StoreRef("MAIN", "other"), "CNY")));
        var controller =
                new InternalPlatstoreHostController(
                        null,
                        null,
                        null,
                        null,
                        null,
                        activation,
                        mock(DataSource.class),
                        n -> n,
                        null,
                        uow,
                        orders);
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
}
