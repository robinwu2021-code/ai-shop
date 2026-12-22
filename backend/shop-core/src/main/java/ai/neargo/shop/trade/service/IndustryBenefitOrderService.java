package ai.neargo.shop.trade.service;

import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Benefit;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Quote;
import ai.neargo.shop.trade.service.StoreOrderService.CreateCmd;
import ai.neargo.shop.trade.service.StoreOrderService.Scope;
import ai.neargo.shop.trade.service.StoreOrderService.StoreSaleView;

/**
 * 行业结账用活动和券（TDD-行业结账用活动和券）：餐饮、美业只说用哪些，金额由零售按柜台同一套顺序算
 * （活动 → 券 → 整单优惠），再走 {@link StoreOrderService#create} 建单并占用。
 *
 * <p>命令里的 {@code adjustments} 只有行业自己的整单优惠；活动与券由这里加上。
 */
public interface IndustryBenefitOrderService {

    /** 只读试算：不存报价、不占名额和券。点名的活动或券用不上，与 {@link #create} 一样整笔拒绝。 */
    Quote quote(Scope scope, CreateCmd order, Benefit benefit);

    /**
     * 算价、占用、建单。同一 {@code clientOrderNo} 只建一单，再送回原单，也不重新算价（券已被这一单自己占着）。
     * 应收与 {@link Benefit#expectedTotalMinor} 不符回 {@code PRICE_CHANGED}，不建单。
     */
    StoreSaleView create(Scope scope, CreateCmd order, Benefit benefit);
}
