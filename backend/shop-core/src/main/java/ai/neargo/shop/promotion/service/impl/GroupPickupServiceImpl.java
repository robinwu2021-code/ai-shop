package ai.neargo.shop.promotion.service.impl;

import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.promotion.assembler.GroupViewAssembler;
import ai.neargo.shop.promotion.dto.GroupVOs;
import ai.neargo.shop.promotion.dto.GroupVOs.GroupBuyVO;
import ai.neargo.shop.promotion.dto.GroupVOs.GroupPickupOrderVO;
import ai.neargo.shop.promotion.entity.MktGroupBuy;
import ai.neargo.shop.promotion.service.GroupPickupService;
import ai.neargo.shop.spi.fulfillment.GroupPickupPort;
import ai.neargo.shop.spi.trade.FulfillmentQueryPort;
import ai.neargo.shop.spi.trade.OrderLogAction;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** 发起人的履约动作（E16）：看本团待取订单、签收整批、逐单核销。 */
@Service
public class GroupPickupServiceImpl implements GroupPickupService {

    private final GroupPickupPort groupPickupPort;
    private final FulfillmentQueryPort fulfillmentPort;
    private final GroupBuyFinder finder;
    private final GroupViewAssembler views;

    public GroupPickupServiceImpl(GroupPickupPort groupPickupPort,
                                  FulfillmentQueryPort fulfillmentPort,
                                  GroupBuyFinder finder,
                                  GroupViewAssembler views) {
        this.groupPickupPort = groupPickupPort;
        this.fulfillmentPort = fulfillmentPort;
        this.finder = finder;
        this.views = views;
    }

    @Override
    public List<GroupPickupOrderVO> groupPickupOrders(String groupNo) {
        requireOwner(groupNo);
        return fulfillmentPort.ordersOfGroup(groupNo, null).stream()
                .map(o -> new GroupPickupOrderVO(o.subOrderNo(), o.buyerNickname(),
                        o.verifyCode(), o.status(),
                        o.items().stream()
                                .map(i -> new GroupVOs.ItemVO(i.goodsNo(), i.title(), i.spec(), i.qty()))
                                .toList()))
                .toList();
    }

    @Override
    @Transactional
    public GroupBuyVO confirmGroupBatch(String groupNo) {
        MktGroupBuy g = requireOwner(groupNo);
        // 验收清单：「团不存在」由 requireOwner 里的查询负责；这里管「没有邻里自提点」
        if (!groupPickupPort.receive(groupNo, SecurityUtils.currentUserNo())) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return views.toGroupBuyVO(g, true);
    }

    @Override
    @Transactional
    public GroupPickupOrderVO verifyGroupPickup(String groupNo, String verifyCode) {
        String userNo = SecurityUtils.currentUserNo();
        requireOwner(groupNo);

        /*
         * 未签收不许核销：货还没到发起人手里就逐单核销，等于替商家确认了一件没发生的事，
         * 真出了少件谁也说不清是路上丢的还是没送到。
         */
        var pickup = groupPickupPort.findByGroup(groupNo)
                .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
        if (pickup.receivedAt() == null) {
            throw BizException.of(ErrorCode.ORDER_STATE_ILLEGAL);
        }

        // 验收清单：「核销码无效」
        var order = fulfillmentPort.findByVerifyCode(verifyCode)
                .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
        /*
         * 验收清单：「这单不属于本团」。**核销的作用域就是 groupNo**（ADR-005 / E16）——
         * 不按团裁剪的话，任何开过团的人都能拿别人团的码来核销。
         * 这条在 mock 里实测过：拿别单的码会被拒。
         */
        if (!groupNo.equals(order.groupNo())) {
            throw BizException.of(ErrorCode.NOT_THIS_PICKUP_POINT);
        }
        // 验收清单：「该订单已核销」
        if (!fulfillmentPort.complete(order.subOrderNo(), userNo, OrderLogAction.NEIGHBOR_PICKUP_VERIFIED.note())) {
            throw BizException.of(ErrorCode.ALREADY_VERIFIED);
        }
        return new GroupPickupOrderVO(order.subOrderNo(), order.buyerNickname(),
                order.verifyCode(), "COMPLETED",
                order.items().stream()
                        .map(i -> new GroupVOs.ItemVO(i.goodsNo(), i.title(), i.spec(), i.qty()))
                        .toList());
    }

    /**
     * 取团并校验当前用户是发起人。
     * 验收清单里「只有发起人能签收」「只有发起人能核销本团」两条都落在这里 ——
     * 写成一个方法而不是两处各判一次，避免其中一处将来被改松。
     */
    private MktGroupBuy requireOwner(String groupNo) {
        MktGroupBuy g = finder.require(groupNo);
        String userNo = SecurityUtils.currentUserNo();
        if (!userNo.equals(g.getInitiatorUserNo())) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        return g;
    }
}
