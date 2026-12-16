package ai.neargo.shop.paybridge;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.pay.acquiring.service.MerchantPaymentQueryService;
import ai.neargo.shop.pay.client.PayBizInternalApi;
import ai.neargo.shop.payclient.impl.RemoteBizPaymentAppService;
import ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection;

import java.util.List;
import java.util.Optional;

/**
 * 门店订单收款的回查（订单改造 C2，Pocket 仓 {@code docs/订单调用链与查询方案-2026-12-15.md} §3.2 第 7 步）：
 * 推送只是通知，入账前一律按支付单号向 near-pay 再取一次。走商家收银台的只读口（{@code /internal/pay/v1/biz/stores/{s}/…}），
 * 不论支付单是哪种业务类型、哪个入口建的都查得到；这些口要求带操作员，系统回查记成 {@value #OPERATOR}。
 */
public class StoreOrderCollectionLookup {

    /** 回查、对帐时记在 near-pay 的操作员（只校验非空，不做权限判断） */
    public static final String OPERATOR = "SYSTEM-RECON";

    private final PayBizInternalApi pay;

    public StoreOrderCollectionLookup(PayBizInternalApi pay) {
        this.pay = pay;
    }

    /**
     * 已收成功（含之后部分 / 全额退款）的支付单；没有、或还没收成功时为空。
     *
     * @param bizType 期望的业务类型（{@code STORE_ORDER}、{@code BIZ_COLLECT}）；不符的当作不是本单的收款
     * @throws RuntimeException near-pay 不可达等暂时错误，调用方重试
     */
    public Optional<PaidCollection> paid(String storeNo, String payOrderNo, String bizType) {
        return paidAsAnyOf(storeNo, payOrderNo, java.util.Set.of(bizType));
    }

    /** 同上，业务类型是其中之一即可（对帐：门店订单出码 STORE_ORDER，与「＋收款」带订单号的 BIZ_COLLECT） */
    public Optional<PaidCollection> paidAsAnyOf(String storeNo, String payOrderNo, java.util.Set<String> bizTypes) {
        MerchantPaymentQueryService.Detail detail;
        try {
            detail = RemoteBizPaymentAppService.unwrap(() -> pay.paymentDetail(storeNo, payOrderNo, OPERATOR));
        } catch (BizException e) {
            if (e.errorCode() == ErrorCode.NOT_FOUND) return Optional.empty();
            throw e;
        }
        var row = detail == null ? null : detail.row();
        if (row == null || row.paidMinor() <= 0 || row.bizRef() == null || row.bizRef().no() == null
                || !bizTypes.contains(row.bizRef().kind()) || !payOrderNo.equals(row.payOrderNo())) {
            return Optional.empty();
        }
        return Optional.of(new PaidCollection(row.payOrderNo(), storeNo, row.bizRef().no(), row.currency(),
                row.paidMinor(), row.channel(), row.method(), row.payEntry(), row.succeededAt()));
    }

    /**
     * 本店记在这张业务单名下、已收成功的收款单号（最多 50 笔）。near-pay C4 起含门店订单出码 / 付款链接（{@code STORE_ORDER}），
     * 之前只列「＋收款」（{@code BIZ_COLLECT}）
     */
    public List<String> paidCollectionsOf(String storeNo, String bizNo) {
        var receipts = RemoteBizPaymentAppService.unwrap(() -> pay.receipts(storeNo, OPERATOR, bizNo));
        if (receipts == null || receipts.links() == null) return List.of();
        return receipts.links().stream().filter(l -> l.paidMinor() > 0).map(l -> l.payOrderNo()).toList();
    }
}
