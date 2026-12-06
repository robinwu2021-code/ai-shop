package ai.neargo.shop.portal.biz;

import ai.neargo.commerce.api.foundation.FoundationQueryFacade.StoreContext;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.user.StoreState;
import ai.neargo.shop.spi.user.MerchantQueryPort;

import com.fasterxml.jackson.annotation.JsonUnwrapped;

import java.util.Optional;

/**
 * 门店经营上下文（{@code GET /biz/stores/{storeNo}/context}）的宿主视图：可移植 commerce 的 {@link StoreContext}
 * 原样平铺，再加 B 端建店核验要的宿主字段（TDD-B端建店默认经营市场 AC6，Flutter 契约 CurrentStoreCommercialContext）。
 *
 * <p>门店名、地址、经营市场是宿主的事实，不进可移植模块；取不到就为空，不编造。行业与子业态取门店存的码，
 * 没存时按默认映射等于经营类型。
 */
public record HostStoreContext(
        @JsonUnwrapped StoreContext context,
        String storeName,
        String address,
        String market,
        String currency,
        Integer currencyScale,
        String timeZone,
        String industryCode,
        String subIndustryCode,
        /** 门店状态块（09-API设计 §0.4）；取不到为空 */
        StoreState state,
        /** 服务端能力位（台湾 P0 K5）：App 条件 = 编译开关 ∧ 能力位 */
        Capabilities capabilities) {

    /**
     * @param onboardingV2     新进件链路（灰度与紧急关闭）
     * @param planConfirmation 建店后引导选方案；打开时新店建好即进入 PENDING_OPEN，下方案单开通
     * @param invoiceUsage     主体的发票使用类型（台湾发票 P1 S8）：UNIFORM_INVOICE / EXEMPT_SMALL /
     *                         NONE_NATURAL_PERSON；未申报或取不到为空
     * @param invoiceEligible  能否开通与开立电子发票，与服务端拦截同一判断（拦截开关关闭时恒为 true）；
     *                         App 据此决定是否显示发票入口
     */
    public record Capabilities(boolean onboardingV2, boolean planConfirmation, String invoiceUsage,
                               boolean invoiceEligible) {
        public static final Capabilities NONE = new Capabilities(false, false, null, true);

        public Capabilities(boolean onboardingV2, boolean planConfirmation) {
            this(onboardingV2, planConfirmation, null, true);
        }

        Capabilities withInvoice(String usage, boolean eligible) {
            return new Capabilities(onboardingV2, planConfirmation, usage, eligible);
        }
    }

    static HostStoreContext of(StoreContext context, Optional<MerchantQueryPort.StoreProfile> profile,
                               Optional<MarketPort.MarketBrief> market) {
        return of(context, profile, market, Optional.empty());
    }

    static HostStoreContext of(StoreContext context, Optional<MerchantQueryPort.StoreProfile> profile,
                               Optional<MarketPort.MarketBrief> market,
                               Optional<StoreState> state) {
        return of(context, profile, market, state, Capabilities.NONE);
    }

    static HostStoreContext of(StoreContext context, Optional<MerchantQueryPort.StoreProfile> profile,
                               Optional<MarketPort.MarketBrief> market,
                               Optional<StoreState> state, Capabilities capabilities) {
        var p = profile.orElse(null);
        var m = market.orElse(null);
        String type = context.businessTypeCode();
        return new HostStoreContext(context,
                p == null ? null : p.name(),
                p == null ? null : p.address(),
                p == null ? null : p.market(),
                m == null ? null : m.currency(),
                m == null ? null : m.currencyScale(),
                m == null ? null : m.timeZone(),
                // 建店存了行业码（V643，TDD-子行业与能力端验收 B6）就用存的，否则按默认映射等于经营类型
                p != null && p.industryCode() != null ? p.industryCode() : type,
                p != null && p.subIndustryCode() != null ? p.subIndustryCode() : type,
                state.orElse(null),
                capabilities);
    }
}
