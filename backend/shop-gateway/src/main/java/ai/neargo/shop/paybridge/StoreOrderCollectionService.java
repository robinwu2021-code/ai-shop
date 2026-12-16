package ai.neargo.shop.paybridge;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.pay.biz.PayBizFacade.CollectView;
import ai.neargo.shop.payclient.BizPaymentAppService;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.TradeMappers;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.trade.service.CollectionAttempts;
import ai.neargo.shop.trade.service.impl.StoreSaleNumbers;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 门店订单出码 / 付款链接（订单改造 C4，调用链 §3.2、§3.4）。
 *
 * <p>ai-shop 管「能不能收、收多少」：本店本商户的门店零售单或美业柜台单（订单改造 V4）、还在 {@code WAIT_PAY}、金额等于应付减已收、没有终端收款在进行中。
 * near-pay 管「同一请求只建一张」：收款单号由门店、门店订单号、请求键算出（同一个请求键重放算出同一个号），near-pay 按它
 * 幂等，并在建新收款单前作废同单别的待付收款单（「换一组码」）。
 *
 * <p>扫码篇 M6a（ADR-071）：建单前先在收款尝试表占位（{@link CollectionAttempts#begin}，单号即尝试号），与终端收款同一个
 * 占用键——有终端收款进行中不能出码；换码时旧的一笔记 REPLACED（Q1）。near-pay 明确拒绝置 FAILED（换码时旧的改回待付），
 * 结果不明置 UNKNOWN 交合并对账。
 */
@Service
public class StoreOrderCollectionService {

    static final Set<String> PRESENT = Set.of("QR", "LINK");
    private static final String TENANT = "MAIN";

    public record Create(String storeOrderNo, String presentAs, String requestKey, Long amountMinor, Integer expireMinutes) {}

    private final TradeMappers.SubOrderMapper subOrders;
    private final StoreOrderSettlementService settlements;
    private final ObjectProvider<CollectionAttempts> attempts;
    private final BizPaymentAppService pay;
    private final Clock clock;

    @Autowired
    public StoreOrderCollectionService(TradeMappers.SubOrderMapper subOrders, StoreOrderSettlementService settlements,
                                       ObjectProvider<CollectionAttempts> attempts, BizPaymentAppService pay) {
        this(subOrders, settlements, attempts, pay, Clock.systemUTC());
    }

    StoreOrderCollectionService(TradeMappers.SubOrderMapper subOrders, StoreOrderSettlementService settlements,
                                ObjectProvider<CollectionAttempts> attempts, BizPaymentAppService pay, Clock clock) {
        this.subOrders = subOrders;
        this.settlements = settlements;
        this.attempts = attempts;
        this.pay = pay;
        this.clock = clock;
    }

    /** 占位行的过期时间（建成后换成 near-pay 给的）：只用来放开一直没确认的占位，宁长勿短 */
    static final Duration PLACEHOLDER_EXPIRY = Duration.ofDays(1);

    public CollectView create(String merchantNo, String storeNo, Create c) {
        return create(merchantNo, storeNo, null, c);
    }

    /** @param operatorNo 发起的员工（记在收款尝试上，可空） */
    public CollectView create(String merchantNo, String storeNo, String operatorNo, Create c) {
        if (c.presentAs() == null || !PRESENT.contains(c.presentAs())) throw BizException.of(ErrorCode.BAD_REQUEST);
        OrdSubOrder sub = subOrders.selectOne(new QueryWrapper<OrdSubOrder>().eq("tenant_no", TENANT)
                .eq("entity_no", merchantNo).eq("store_no", storeNo).apply(StoreSaleNumbers.COLLECTABLE)
                .eq("store_order_no", c.storeOrderNo()));
        if (sub == null) throw BizException.of(ErrorCode.NOT_FOUND);
        if (!OrdSubOrder.WAIT_PAY.equals(sub.getStatus())) throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
        long due = sub.getPayAmount() - settlements.paidMinor(sub.getEntityNo(), sub.getStoreNo(), sub.getStoreOrderNo(),
                sub.getCurrency());
        if (due <= 0) throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
        if (c.amountMinor() != null && c.amountMinor() != due) throw BizException.of(ErrorCode.STORE_ORDER_AMOUNT_EXCEEDS_DUE);
        // near-pay 对 TWD 只收整数元（G4）
        if ("TWD".equals(sub.getCurrency()) && due % 100 != 0) throw BizException.of(ErrorCode.BAD_REQUEST);
        String outOrderNo = outOrderNo(storeNo, sub.getStoreOrderNo(), c.requestKey());
        CollectionAttempts local = attempts.getIfAvailable();
        if (local == null) {
            return pay.collectStoreOrder(storeNo, due, sub.getStoreOrderNo(), c.presentAs(), c.expireMinutes(), outOrderNo);
        }
        CollectionAttempts.Begun begun = local.begin(sub.getEntityNo(), storeNo, sub.getStoreOrderNo(), c.presentAs(),
                outOrderNo, due, sub.getCurrency(), clock.instant().plus(PLACEHOLDER_EXPIRY), operatorNo);
        CollectView view;
        try {
            view = pay.collectStoreOrder(storeNo, due, sub.getStoreOrderNo(), c.presentAs(), c.expireMinutes(), outOrderNo);
        } catch (BizException rejected) {
            local.rejected(begun, rejected.errorCode().name());
            throw rejected;
        } catch (RuntimeException unknown) {
            local.unknown(outOrderNo);
            throw unknown;
        }
        local.created(outOrderNo, view.payOrderNo(), Instant.ofEpochMilli(view.expireAt()));
        return view;
    }

    /** {@code SOC} 收款单号（{@link CollectionNumbers}）：门店｜门店订单号｜请求键 */
    static String outOrderNo(String storeNo, String storeOrderNo, String requestKey) {
        return CollectionNumbers.of(CollectionNumbers.STORE_ORDER, storeNo, storeOrderNo, requestKey);
    }
}
