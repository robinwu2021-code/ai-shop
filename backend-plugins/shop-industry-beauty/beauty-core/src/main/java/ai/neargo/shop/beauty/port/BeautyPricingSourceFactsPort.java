package ai.neargo.shop.beauty.port;

import ai.neargo.shop.beauty.service.impl.PricedCheckout;
import ai.neargo.shop.beauty.service.impl.StoreSaleCheckout;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.spi.trade.IndustrySourceDeclaration;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort;
import ai.neargo.shop.spi.trade.PricingSourceRef;

import java.util.List;
import java.util.Set;

/** 美业向零售登记的定价来源：一张工单（TDD-美业接零售试算与记履约 §2.3）。只给员工侧用，顾客自助试算还没做。 */
public final class BeautyPricingSourceFactsPort implements PricingSourceFactsPort {
    /** 定价模板与门店定价配置用的行业码。 */
    public static final String INDUSTRY_CODE = "BEAUTY_SERVICE";
    private static final IndustrySourceDeclaration DECLARATION = new IndustrySourceDeclaration(StoreSaleCheckout.CALLER,
            INDUSTRY_CODE, List.of(PricedCheckout.SOURCE_TYPE), Set.of(PricedCheckout.SOURCE_TYPE), Set.of(),
            Set.of(PricedCheckout.SOURCE_TYPE), Set.of(Fulfillments.STORE_VERIFY), true);

    private final PricedCheckout checkout;

    public BeautyPricingSourceFactsPort(PricedCheckout checkout) {
        this.checkout = checkout;
    }

    @Override
    public String sourceSystem() {
        return StoreSaleCheckout.CALLER;
    }

    @Override
    public IndustrySourceDeclaration declaration() {
        return DECLARATION;
    }

    @Override
    public Snapshot staff(Scope scope, PricingSourceRef source) {
        return checkout.snapshot(scope, source);
    }

    @Override
    public Snapshot customer(PricingSourceRef source, Credentials credentials) {
        throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }

    @Override
    public Party party(IndustryOrderPort.Command command) {
        return checkout.party(command);
    }
}
