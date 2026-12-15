package ai.neargo.shop.paybridge;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.pay.biz.PayBizFacade.CollectView;
import ai.neargo.shop.payclient.BizPaymentAppService;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.TradeMappers;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.trade.service.StoreTerminalPaymentService;
import ai.neargo.shop.trade.service.impl.StoreSaleNumbers;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * 门店订单出码 / 付款链接（订单改造 C4，调用链 §3.2、§3.4）。
 *
 * <p>ai-shop 管「能不能收、收多少」：本店本商户的门店零售单、还在 {@code WAIT_PAY}、金额等于应付减已收、没有终端收款在进行中。
 * near-pay 管「同一请求只建一张」：收款单号由门店、门店订单号、请求键算出（同一个请求键重放算出同一个号），near-pay 按它
 * 幂等，并在建新收款单前作废同单别的待付收款单（「换一组码」）。
 */
@Service
public class StoreOrderCollectionService {

    /** 与 {@code StoreOrderServiceImpl.STORE_SALE} 相同（那个常量包内可见） */
    static final String STORE_SALE = "STORE_SALE";
    static final Set<String> PRESENT = Set.of("QR", "LINK");
    private static final String TENANT = "MAIN";

    public record Create(String storeOrderNo, String presentAs, String requestKey, Long amountMinor, Integer expireMinutes) {}

    private final TradeMappers.SubOrderMapper subOrders;
    private final StoreOrderSettlementService settlements;
    private final ObjectProvider<StoreTerminalPaymentService> terminals;
    private final BizPaymentAppService pay;

    public StoreOrderCollectionService(TradeMappers.SubOrderMapper subOrders, StoreOrderSettlementService settlements,
                                       ObjectProvider<StoreTerminalPaymentService> terminals, BizPaymentAppService pay) {
        this.subOrders = subOrders;
        this.settlements = settlements;
        this.terminals = terminals;
        this.pay = pay;
    }

    public CollectView create(String merchantNo, String storeNo, Create c) {
        if (c.presentAs() == null || !PRESENT.contains(c.presentAs())) throw BizException.of(ErrorCode.BAD_REQUEST);
        OrdSubOrder sub = subOrders.selectOne(new QueryWrapper<OrdSubOrder>().eq("tenant_no", TENANT)
                .eq("entity_no", merchantNo).eq("store_no", storeNo).eq("admission_kind", STORE_SALE)
                .apply(StoreSaleNumbers.MATCH, c.storeOrderNo()).last("LIMIT 1"));
        if (sub == null) throw BizException.of(ErrorCode.NOT_FOUND);
        if (!OrdSubOrder.WAIT_PAY.equals(sub.getStatus())) throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
        long due = sub.getPayAmount() - settlements.paidMinor(sub.getEntityNo(), sub.getStoreNo(), sub.getStoreOrderNo(),
                sub.getCurrency());
        if (due <= 0) throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
        if (c.amountMinor() != null && c.amountMinor() != due) throw BizException.of(ErrorCode.STORE_ORDER_AMOUNT_EXCEEDS_DUE);
        // near-pay 对 TWD 只收整数元（G4）
        if ("TWD".equals(sub.getCurrency()) && due % 100 != 0) throw BizException.of(ErrorCode.BAD_REQUEST);
        StoreTerminalPaymentService terminal = terminals.getIfAvailable();
        if (terminal != null && terminal.hasActive(sub.getStoreOrderNo())) {
            throw BizException.of(ErrorCode.STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS);
        }
        return pay.collectStoreOrder(storeNo, due, sub.getStoreOrderNo(), c.presentAs(), c.expireMinutes(),
                outOrderNo(storeNo, sub.getStoreOrderNo(), c.requestKey()));
    }

    /** {@code SOC} + SHA-256(门店|门店订单号|请求键) 前 29 位十六进制：同一请求重放同一个号，不同请求、不同单不同号 */
    static String outOrderNo(String storeNo, String storeOrderNo, String requestKey) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256")
                    .digest((storeNo + "|" + storeOrderNo + "|" + requestKey).getBytes(StandardCharsets.UTF_8));
            return "SOC" + HexFormat.of().formatHex(h).substring(0, 29).toUpperCase(java.util.Locale.ROOT);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
