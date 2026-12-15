package ai.neargo.shop.food.service;

import ai.neargo.shop.food.dto.CheckTenderVO;

/**
 * 一桌后付的帐单（只读）。收款不在这里：结帐建一张门店订单（{@link DiningCheckoutService#staffCheckout}），
 * 之后走通用的门店订单收款（订单改造 V2，原 {@code staffCollect} 与 {@code DiningTenderGateway} 已删）。
 */
public interface DiningTenderService {
    CheckTenderVO staffTender(String entity, String store, String actor, String checkNo);
}
