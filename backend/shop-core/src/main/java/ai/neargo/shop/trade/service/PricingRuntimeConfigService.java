package ai.neargo.shop.trade.service;

import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import ai.neargo.shop.trade.dto.PricingPreparation.RuntimeConfig;

/** Read an active publication for an already authorized server scope; never fall back to its working draft. */
public interface PricingRuntimeConfigService {
    /** 门店有且只有一份启用的定价配置；只看配置，不核对能力证据 */
    boolean active(Scope scope, String industry);
    RuntimeConfig resolve(Scope scope, String industry);
}
