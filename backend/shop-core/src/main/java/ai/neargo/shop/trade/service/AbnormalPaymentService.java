package ai.neargo.shop.trade.service;

import java.util.List;

/**
 * 异常收款待办：付清后又到的重复款（DUPLICATE）、多收的（AMOUNT_MISMATCH）。不自动退，有退款权限的人确认后原路退。
 * 关单后才到的（LATE，含线上）、线上付的多收，都由定时任务自动退，失败满次数停下来的才进这里；刷卡机收的由终端异常单退回原终端。
 * 线上合并付款记的是几家店合计的钱：只给能看到全部门店的人看，单店不给。
 */
public interface AbnormalPaymentService {

    /**
     * @param entityNo 空 = 登录人数据域内的全部商家（运营端）
     * @param done     假 = 待退回，真 = 已退回
     */
    List<Item> list(String entityNo, String storeNo, boolean done, int limit);

    /** 确认退回。退款号由支付单号算出，重复点、处理中再点都回同一笔，不会退两次；渠道明确失败后再点换一个退款号重新退 */
    Result confirm(String entityNo, String storeNo, String payOrderNo, String operatorNo);

    /** 时间是毫秒。{@code paidMinor} 这笔到账多少，{@code returnMinor} 该退回多少（多收的只退超出部分） */
    record Item(String merchantNo, String storeNo, String storeOrderNo, String payOrderNo, String reason, long paidMinor,
            long returnMinor, String currency, String payChannel, Long receivedAt, String refundNo, Long returnedAt,
            String returnedBy) { }

    /** {@code status}：SUCCEEDED 已退回、PROCESSING 处理中、FAILED 渠道退款失败（仍在待办里，可再次确认重退） */
    record Result(String payOrderNo, String refundNo, String status, long returnMinor, String currency) { }
}
