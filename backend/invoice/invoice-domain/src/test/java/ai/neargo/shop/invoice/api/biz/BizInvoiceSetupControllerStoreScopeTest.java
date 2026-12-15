package ai.neargo.shop.invoice.api.biz;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.invoice.dto.InvoiceDtos.NumberRangeReq;
import ai.neargo.shop.invoice.dto.InvoiceDtos.ProviderRangeReq;
import ai.neargo.shop.invoice.service.InvoiceSetupService;
import ai.neargo.shop.spi.invoice.InvoicePort.Scope;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * CR-01：号段接口请求里的 {@code storeNo} 要按登录人能动的门店校验，不能只看「门店属于主体」。
 * 同主体只授权了 A 店的店员，不能给 B 店登记号段、以 B 店名义领字轨，也不能用 {@code ALL} 看全主体号段。
 */
class BizInvoiceSetupControllerStoreScopeTest {

    final InvoiceSetupService setup = mock(InvoiceSetupService.class);
    final BizInvoiceSetupController controller = new BizInvoiceSetupController(setup);

    @BeforeEach
    void login() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(LoginUser.merchant("M1", "店員"), "", List.of()));
    }

    @AfterEach
    void clear() {
        BizContext.clear();
        SecurityContextHolder.clearContext();
    }

    private static void staffOfStoreA() {
        BizContext.set(new BizContext("E1", Set.of(), Set.of(), Set.of("A"), "A", false));
    }

    private static void owner() {
        BizContext.set(new BizContext("E1", Set.of(), Set.of(), Set.of("A", "B"), "A", true));
    }

    private static NumberRangeReq range(String storeNo) {
        return new NumberRangeReq("TW_EGUI", "11512", "AB", 0, 49, storeNo);
    }

    private static void assertForbidden(Runnable call) {
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(BizException.class, call::run).errorCode());
    }

    @Test
    void staffCannotActOnAStoreTheyAreNotGrantedTo() {
        staffOfStoreA();
        assertForbidden(() -> controller.addRange(range("B"), null));
        assertForbidden(() -> controller.fetchProviderRange(new ProviderRangeReq("11512", "B")));
        assertForbidden(() -> controller.ranges(null, "B"));
        assertForbidden(() -> controller.ranges(null, "ALL"));
        verifyNoInteractions(setup);
    }

    @Test
    void staffCanActOnTheirOwnStoreAndTheDefault() {
        staffOfStoreA();
        var scope = new Scope("MAIN", "E1", "A", "M1");
        controller.addRange(range("A"), null);
        controller.fetchProviderRange(new ProviderRangeReq("11512", "A"));
        controller.fetchProviderRange(null);
        controller.ranges(null, null);
        controller.ranges(null, "*");
        verify(setup).addRange(eq(scope), any(), isNull());
        verify(setup).fetchProviderRange(scope, "11512", "A", null);
        verify(setup).fetchProviderRange(scope, null, null, null);
        verify(setup).ranges(scope, null, "A");
        verify(setup).ranges(scope, null, "*");
    }

    /** {@code '*'} / {@code ALL} 作归属门店仍交给服务层按「必须指定门店」拒绝（10400），这里不改成 403。 */
    @Test
    void sharedOrAllAsTargetStoreIsLeftToTheServiceValidation() {
        staffOfStoreA();
        controller.addRange(range("*"), null);
        controller.addRange(range("ALL"), null);
        verify(setup).addRange(any(), eq(range("*")), isNull());
        verify(setup).addRange(any(), eq(range("ALL")), isNull());
    }

    @Test
    void ownerMayListAllStoresAndActOnAnyOwnedStore() {
        owner();
        var scope = new Scope("MAIN", "E1", "A", "M1");
        controller.ranges("11512", "ALL");
        controller.addRange(range("B"), null);
        verify(setup).ranges(scope, "11512", "ALL");
        verify(setup).addRange(scope, range("B"), null);
    }
}
