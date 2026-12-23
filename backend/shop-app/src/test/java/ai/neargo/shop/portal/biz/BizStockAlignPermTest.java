package ai.neargo.shop.portal.biz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.LivePermResolver;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.PermChecker;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.invbridge.InventoryOverviewQuery;
import ai.neargo.shop.invbridge.StockAlignmentService;
import ai.neargo.shop.invbridge.StockReconcileService;
import ai.neargo.shop.invbridge.StockSyncAppService;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.context.SecurityContextHolder;

/** 门店可售量对齐的权限：走真实注解与真实判权，角色权限取预置基线（TDD-店长门店可售量对齐）。 */
class BizStockAlignPermTest {

    private static final String ENTITY = "E1";
    private static final String STORE = "ST-A";
    private static final String OTHER_STORE = "ST-B";

    private AnnotationConfigApplicationContext context;
    private BizStockSyncController api;
    private StockAlignmentService alignment;
    private StockSyncAppService sync;
    private StockReconcileService reconcile;

    @BeforeEach
    void setup() {
        context = new AnnotationConfigApplicationContext(Config.class);
        api = context.getBean(BizStockSyncController.class);
        alignment = context.getBean(StockAlignmentService.class);
        sync = context.getBean(StockSyncAppService.class);
        reconcile = context.getBean(StockReconcileService.class);
    }

    @AfterEach
    void clear() {
        context.close();
        SecurityContextHolder.clearContext();
        BizContext.clear();
    }

    private static void login(boolean owner, Set<String> perms) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(LoginUser.merchant("ACT", "B"), "", List.of()));
        BizContext.set(new BizContext(ENTITY, Set.of(), Set.of(), Set.of(STORE), STORE, owner,
                Map.of(), Map.of(STORE, perms)));
    }

    private static void loginAs(String role) {
        login(BizPerms.OWNER.equals(role), BizPerms.of(Set.of(role)));
    }

    private List<ThrowingCallable> alignCalls(String storeNo) {
        return List.of(
                () -> api.previewAlignment(storeNo, new BizStockSyncController.AlignPreviewReq("COUNT")),
                () -> api.confirmAlignmentBatch(storeNo, "AL1",
                        new BizStockSyncController.AlignBatchConfirmReq("OP1", "V1")),
                () -> api.confirm(storeNo, new BizStockSyncController.AlignReq("COUNT")));
    }

    /** 对齐页要用的四个读接口 */
    private List<ThrowingCallable> readCalls() {
        return List.of(
                () -> api.state(STORE),
                () -> api.alignment(STORE),
                () -> api.overviewBatch(STORE, new BizStockSyncController.OverviewBatchReq(List.of("SKU"))),
                () -> api.alignmentResult(STORE, "AL1"));
    }

    private static void assertRejected(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    @ParameterizedTest
    @ValueSource(strings = {BizPerms.MANAGER, BizPerms.OWNER})
    @DisplayName("AC1、AC4 店长与店主可以预览和确认")
    void managerAndOwnerCanAlign(String role) throws Throwable {
        loginAs(role);
        for (ThrowingCallable call : alignCalls(STORE)) {
            call.call();
        }
        verify(alignment).preview(ENTITY, STORE, "COUNT", "ACT");
        verify(alignment).confirm(ENTITY, STORE, "AL1", "OP1", "V1", "ACT");
        verify(sync).confirmAlignment(ENTITY, STORE, "COUNT", "ACT");
    }

    @ParameterizedTest
    @ValueSource(strings = {BizPerms.MANAGER, BizPerms.PICKER})
    @DisplayName("AC6 有 biz:stock 的店长、理货员看得到同步状态、对齐清单、总览和批次结果")
    void managerAndPickerCanRead(String role) {
        loginAs(role);
        readCalls().forEach(call -> assertThatCode(call).doesNotThrowAnyException());
    }

    @Test
    @DisplayName("AC6 只有 biz:stock:align 时看不到，店员也看不到")
    void readsNeedStock() {
        login(false, Set.of(BizPerms.STOCK_ALIGN));
        readCalls().forEach(call -> assertRejected(call, ErrorCode.BIZ_ROLE_FORBIDDEN));
        loginAs(BizPerms.CLERK);
        readCalls().forEach(call -> assertRejected(call, ErrorCode.BIZ_ROLE_FORBIDDEN));
    }

    @ParameterizedTest
    @ValueSource(strings = {BizPerms.PICKER, BizPerms.CLERK})
    @DisplayName("AC2 理货员、店员被拒，理货员的 biz:stock 不够")
    void pickerAndClerkCannotAlign(String role) {
        loginAs(role);
        alignCalls(STORE).forEach(call -> assertRejected(call, ErrorCode.BIZ_ROLE_FORBIDDEN));
        verifyNoInteractions(alignment, sync);
    }

    @Test
    @DisplayName("AC3 店长不能对齐没有授权的门店")
    void managerCannotAlignAnotherStore() {
        loginAs(BizPerms.MANAGER);
        alignCalls(OTHER_STORE).forEach(call -> assertRejected(call, ErrorCode.FORBIDDEN));
        verifyNoInteractions(alignment);
        verify(sync, never()).confirmAlignment(any(), any(), any(), any());
    }

    @Test
    @DisplayName("AC5 同步开关、可售规则、单品对账仍只有店主能改")
    void managerCannotTouchOwnerOnlySettings() {
        loginAs(BizPerms.MANAGER);
        assertRejected(() -> api.setEnabled(STORE, new BizStockSyncController.EnabledReq(true)),
                ErrorCode.BIZ_ROLE_FORBIDDEN);
        assertRejected(() -> api.saveRule(STORE,
                new BizStockSyncController.RuleReq("STORE", "", "ALL", 0)), ErrorCode.BIZ_ROLE_FORBIDDEN);
        assertRejected(() -> api.reconcile(STORE, new BizStockSyncController.ReconcileReq("SKU", "", "OP")),
                ErrorCode.BIZ_ROLE_FORBIDDEN);
        verifyNoInteractions(alignment, sync, reconcile);
    }

    @Configuration
    @EnableMethodSecurity
    static class Config {
        @Bean("perm")
        PermChecker perm(ObjectProvider<LivePermResolver> live) {
            return new PermChecker(live);
        }

        @Bean
        StockSyncAppService sync() {
            return mock(StockSyncAppService.class);
        }

        @Bean
        InventoryOverviewQuery overview() {
            return mock(InventoryOverviewQuery.class);
        }

        @Bean
        StockReconcileService reconcile() {
            return mock(StockReconcileService.class);
        }

        @Bean
        StockAlignmentService alignment() {
            return mock(StockAlignmentService.class);
        }

        @Bean
        BizStockSyncController api(StockSyncAppService sync, InventoryOverviewQuery overview,
                                   StockReconcileService reconcile, StockAlignmentService alignment) {
            return new BizStockSyncController(sync, overview, reconcile, alignment);
        }
    }
}
