package ai.neargo.shop.merchantbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.brand.ManagementModels.Actor;
import ai.neargo.shop.merchant.brand.ManagementRepository;
import ai.neargo.shop.merchant.brand.ManagementScopeService;
import ai.neargo.shop.merchantbridge.impl.BrandMarketingApplicationServiceImpl;
import ai.neargo.shop.promotion.BrandCouponApplicationService;
import ai.neargo.shop.promotion.BrandMarketingAction;
import ai.neargo.shop.promotion.BrandOrderMarketingService;
import ai.neargo.shop.promotion.cost.BrandPromotionCostService;
import ai.neargo.shop.promotion.service.ActivityPresetService;
import ai.neargo.shop.promotion.service.impl.MarketingCurrency;
import ai.neargo.shop.spi.marketing.BrandPromotionScopePort;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.ObjectMapper;

/** 每个动作只认自己的那一项权限，没有就什么都不做。 */
class BrandMarketingPermissionTest {
    private static final Actor ACTOR = new Actor("MAIN", "MCH:A1");

    private final BrandPromotionAuthority authority = mock(BrandPromotionAuthority.class);
    private final ManagementRepository db = mock(ManagementRepository.class);
    private final BrandOrderMarketingService orders = mock(BrandOrderMarketingService.class);
    private final BrandPromotionCostService costs = mock(BrandPromotionCostService.class);
    private final BrandCouponApplicationService coupons = mock(BrandCouponApplicationService.class);
    private final BrandMarketingApplicationServiceImpl marketing = new BrandMarketingApplicationServiceImpl(authority,
            mock(ManagementScopeService.class), db, mock(BrandPromotionScopePort.class),
            mock(ActivityPresetService.class), orders, costs, coupons, new ObjectMapper(),
            mock(MarketingCurrency.class));

    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource({
        "SAVE_ACTIVITY, promotion.activity.manage",
        "PUBLISH_ACTIVITY, promotion.activity.publish",
        "PAUSE_ACTIVITY, promotion.activity.manage",
        "SAVE_COUPON, promotion.coupon.manage",
        "PUBLISH_COUPON, promotion.coupon.manage",
        "PAUSE_COUPON, promotion.coupon.manage",
        "PREVIEW_AUDIENCE, promotion.coupon.issue",
        "ISSUE_COUPON, promotion.coupon.issue",
        "SAVE_RULE, promotion.cost.rule.manage",
        "PUBLISH_RULE, promotion.cost.rule.manage"})
    void brandActionsAreRefusedWithoutTheirOwnPermission(BrandMarketingAction action, String permission) {
        when(authority.resolve(any(), any(), any(), any())).thenThrow(BizException.of(ErrorCode.FORBIDDEN));
        refused(action);
        verify(authority).resolve(ACTOR, "M1", "B1", permission);
    }

    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource({
        "GENERATE_STATEMENT, promotion.cost.authorize",
        "CONFIRM_STATEMENT, promotion.cost.confirm",
        "VOID_STATEMENT, promotion.cost.confirm"})
    void statementActionsAreJudgedOnTheExpenseEntity(BrandMarketingAction action, String permission) {
        when(authority.financial(any(), any(), any(), any(), any())).thenThrow(BizException.of(ErrorCode.FORBIDDEN));
        refused(action);
        verify(authority).financial(ACTOR, "M1", "B1", "E2", permission);
    }

    private void refused(BrandMarketingAction action) {
        assertThatThrownBy(() -> marketing.execute(ACTOR, "M1", "B1", action, Map.of("entityNo", "E2"), "7", "key"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        verifyNoInteractions(db, orders, costs, coupons);
    }

    @Test
    @DisplayName("落库的动作码没有变，旧命令回执查得到")
    void persistedCodesStayReadable() {
        assertThat(BrandMarketingAction.values()).extracting(BrandMarketingAction::code).containsExactly(
                "saveActivity", "publishActivity", "pauseActivity", "saveCoupon", "publishCoupon", "pauseCoupon",
                "previewAudience", "issueCoupon", "saveRule", "publishRule", "generateStatement", "confirmStatement",
                "voidStatement");
        assertThat(BrandMarketingAction.of("voidStatement")).isEqualTo(BrandMarketingAction.VOID_STATEMENT);
        assertThatThrownBy(() -> BrandMarketingAction.of("unknown")).isInstanceOf(BizException.class);
    }
}
