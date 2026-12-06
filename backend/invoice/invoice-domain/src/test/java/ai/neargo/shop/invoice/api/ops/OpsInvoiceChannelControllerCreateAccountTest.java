package ai.neargo.shop.invoice.api.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.AccountView;
import ai.neargo.shop.invoice.dto.InvoiceChannelRequestDtos.OpsCreateAccountCommand;
import ai.neargo.shop.invoice.dto.InvoiceChannelRequestDtos.RequestView;
import ai.neargo.shop.invoice.service.InvoiceChannelRequestService;
import ai.neargo.shop.invoice.service.InvoiceChannelService;
import ai.neargo.shop.invoice.service.InvoiceSetupService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** 评审 CR-04 / CR-05：代建账户带代办单时，先校验厂商一致、单还没结束，再建账户 —— 不留挂不上的账户。 */
class OpsInvoiceChannelControllerCreateAccountTest {

    final InvoiceChannelService channels = mock(InvoiceChannelService.class);
    final InvoiceChannelRequestService requests = mock(InvoiceChannelRequestService.class);
    final InvoiceSetupService setup = mock(InvoiceSetupService.class);
    final OpsInvoiceChannelController controller = new OpsInvoiceChannelController(channels, requests, setup);

    @BeforeEach
    void login() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                LoginUser.operator("OPS1", "運營", List.of(), List.of()), "", List.of()));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private void request(String channel, String status) {
        when(requests.find("MAIN", "ICQ1")).thenReturn(Optional.of(new RequestView("ICQ1", "E1", "S1", "TW_EGUI",
                channel, null, null, null, status, null, null, null, "U1", null, null)));
    }

    private static OpsCreateAccountCommand create(String channel) {
        return new OpsCreateAccountCommand("E1", "TW_EGUI", channel, "OFFICE", "ICQ1");
    }

    @Test
    void channelMustMatchTheRequest() {
        request("CETUSTEK", "SUBMITTED");
        var e = assertThrows(BizDetailedException.class, () -> controller.createAccount(create("UNIVERSALEC")));
        assertEquals(ErrorCode.BAD_REQUEST, e.errorCode());
        assertEquals(Map.of("reason", "REQUEST_CHANNEL_MISMATCH", "requestChannel", "CETUSTEK"), e.details());
        verify(channels, never()).createAccount(any(), any());
        verify(setup, never()).saveProfile(any(), any());
    }

    @Test
    void finishedRequestIsRefusedBeforeAnAccountIsCreated() {
        for (String status : List.of("CANCELLED", "REJECTED", "DONE")) {
            request("CETUSTEK", status);
            var e = assertThrows(BizException.class, () -> controller.createAccount(create("CETUSTEK")));
            assertEquals(ErrorCode.INVOICE_STATE_INVALID, e.errorCode(), status);
        }
        verify(channels, never()).createAccount(any(), any());
        verify(requests, never()).attachAccount(any(), any(), any());
    }

    @Test
    void openRequestWithTheSameChannelGetsTheAccountAttached() {
        request("CETUSTEK", "PROCESSING");
        when(setup.profile(any())).thenReturn(Optional.empty());
        when(channels.createAccount(any(), any())).thenReturn(new AccountView("ACC1", "E1", "TW_EGUI", "CETUSTEK",
                "TEST", "12345675", 0, "PENDING", null));
        assertEquals("ACC1", controller.createAccount(create("CETUSTEK")).accountNo());
        verify(requests).attachAccount(any(), eq("ICQ1"), eq("ACC1"));
    }
}
