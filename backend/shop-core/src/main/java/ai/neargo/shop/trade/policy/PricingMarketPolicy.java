package ai.neargo.shop.trade.policy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.pricing.MerchantTaxSnapshot;
import ai.neargo.shop.common.pricing.PriceTaxMode;
import ai.neargo.shop.common.pricing.TaxSettingDefinition;
import ai.neargo.shop.common.pricing.TwInvoiceTax;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.pay.MarketPort.MarketBrief;
import ai.neargo.shop.spi.user.MerchantQueryPort;

import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * 行业试算用哪个市场、哪种币种：只看门店主体所属的市场，不设默认市场（TDD-零售行业端口放开）。
 * 没有市场、市场未启用、小数位不是 2 都拒绝 —— 猜一个市场会把金额标成另一种币。
 */
@Component
public class PricingMarketPolicy {
    /** 试算、税额与收款目前只核对过两位小数的币种 */
    private static final int SUPPORTED_SCALE = 2;

    private final MerchantQueryPort merchants;
    private final MarketPort markets;

    public PricingMarketPolicy(MerchantQueryPort merchants, MarketPort markets) {
        this.merchants = merchants;
        this.markets = markets;
    }

    public MarketBrief require(String entityNo) {
        return Optional.ofNullable(merchants.marketOf(entityNo)).flatMap(markets::find)
                .filter(m -> m.enabled() && m.currencyScale() == SUPPORTED_SCALE)
                .orElseThrow(() -> BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED));
    }

    /** 台湾的门店只能设含税、税率 5% 或 0（TDD-试算与报价统一 §3.5）；其他市场不限 */
    public boolean acceptsTax(String entityNo, int rateBp, PriceTaxMode mode) {
        return !TwInvoiceTax.MARKET.equals(merchants.marketOf(entityNo)) || TwInvoiceTax.accepts(rateBp, mode);
    }

    /** 商家没设过税时用什么：台湾固定含税 5%（X22，用户 2026-12-23 定）；其他市场没有，照平台默认值 */
    public Optional<TaxSettingDefinition> defaultTax(String entityNo) {
        return TwInvoiceTax.MARKET.equals(merchants.marketOf(entityNo))
                ? Optional.of(new TaxSettingDefinition(true, TwInvoiceTax.RATE_BP, PriceTaxMode.INCLUSIVE))
                : Optional.empty();
    }

    /**
     * 这个主体试算用的税设置：台湾的标上按整张单算的算法名，其他市场原样。平台默认税设置不分市场，
     * 保存时挡不住台湾门店继承到未税或别的税率，所以这里再查一次，不合规定的报不了价。
     */
    public MerchantTaxSnapshot localTax(String entityNo, MerchantTaxSnapshot tax) {
        if (!acceptsTax(entityNo, tax.rateBp(), tax.priceTaxMode()))
            throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
        return TwInvoiceTax.MARKET.equals(merchants.marketOf(entityNo)) ? tax.forTaiwan() : tax;
    }
}
