package ai.neargo.shop.beauty.service;

import ai.neargo.shop.beauty.dto.MyWorkOrderBillVO;
import ai.neargo.shop.beauty.dto.PayMyWorkOrderReq;
import ai.neargo.shop.beauty.dto.WorkOrderPaymentLinkVO;

/** 顾客看自己的服务单账单、自己付（TDD-美业顾客自助付款与加项确认 §2.2）。必须在事务外调用。 */
public interface CustomerCheckoutService {
    /** 本人的，或认领过的散客单；别人的与不存在的一样回 10404。 */
    MyWorkOrderBillVO bill(String userNo, String workOrderNo);

    /** 有未付的门店订单就付它，没有就用全部没结的建一张，再要付款链接。不能付回 10409，原因在明细码。 */
    WorkOrderPaymentLinkVO pay(String userNo, PayMyWorkOrderReq req, String idempotencyKey);
}
