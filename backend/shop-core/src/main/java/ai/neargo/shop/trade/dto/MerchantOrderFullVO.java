package ai.neargo.shop.trade.dto;

import ai.neargo.shop.trade.payment.StoreReceiptStatus;
import java.util.List;
import java.util.Map;

/**
 * 商家端订单的完整详情（TDD-B端收款订单与商城接口对齐 P2，B2）：{@link OrderVO} 原样放在 {@code order} 里，
 * 外加商家处理订单要看、而 {@link OrderVO} 没有的几样。
 *
 * <p><b>为什么不往 OrderVO 里加字段</b>：OrderVO 是 C 端与 B 端共用的形状，几十个位置参数、多处位置构造；
 * 往里插字段要改的地方多且未必报错。商家端独有的东西放在这一层，C 端一个字节都不多拿。
 *
 * @param currency 主单币种（OrderVO.amount.currency 同步改为取它，不再写死 CNY）
 * @param remark   顾客下单时的备注
 * @param storeRemark 店内备注，只给商家看；没写过为空
 * @param payments 这单的付款，一条一笔：线上（渠道、渠道交易号）或线下（确认人）
 * @param operations 状态流水，按时间正序
 * @param invoice  顾客申请过发票才有
 * @param deliveries 每行服务做了几份，没有登记过的给空数组
 * @param paymentExceptions 多收的付款，只供显示，不算进上面的金额；没有的给空数组
 * @param payGroup 这笔付款整体的张数与应付，可能含别的门店的订单；没有合并支付单的柜台单为空
 * @param payState 付款状态，与订单列表的同一个值：UNPAID、PAID、PARTIAL_REFUNDED、REFUNDED、CANCELLED、PLATFORM_PAID
 * @param receipts 收过的每一笔，作废的、异常的都在；不是在门店收款的单为空。{@code payments} 只有算数的那些
 */
public record MerchantOrderFullVO(OrderVO order, String currency, String remark, String storeRemark,
                                  Customer customer, Source source,
                                  List<Payment> payments, List<Operation> operations, Invoice invoice,
                                  List<ServiceDeliveryVO> deliveries, List<PaymentExceptionVO> paymentExceptions,
                                  PayGroup payGroup, String payState, List<Receipt> receipts) {

    /** @param phone 口径同 OrderVO.receiver：自送 / 快递给全号，其余后四位 */
    public record Customer(String nickname, String receiverName, String phone, String salutation) {
    }

    /** @param caller RETAIL / FOOD / BEAUTY；存量单可能为空（按零售） */
    public record Source(String caller, String trafficSource, String admissionKind, String payScene) {
    }

    /**
     * @param kind          ONLINE / OFFLINE
     * @param payDocumentNo 主单号（支付根）；线上单在「收款」里可用 channelTradeNo 搜到对应支付订单
     * @param confirmedBy   线下收款的确认人：员工号；旧端点确认的是商家号
     * @param confirmedByName 确认人在这家店填的姓名；没填过、查不到或不是员工的为空
     * @param paymentMethod 实际付款工具；线下收的（柜台单与线上单当面收）是 CASH / BANK_TRANSFER / EXTERNAL_POS / OTHER，线上单走旧入口确认的为空；顾客线上付的是 near-pay 给的方式（LINE_PAY、CARD_WEB 等），没给或 2026-12-25 之前付的为空。CARD 本身不能区分实体刷卡和线上信用卡
     * @param payEntry 原始受理入口，旧单可空
     * @param refundRoute 退款路径 CASH / ORIGINAL / TERMINAL，是否可退仍以退款预览为准
     * @param operatorNo 收款人，同 {@link Receipt#operatorNo}：线下的与 {@code confirmedBy} 同值，收款终端、收款码等是发起收款的人；顾客线上自己付的没有收款人，为空
     * @param operatorName 收款人在这家店填的姓名；没填过、查不到或不是员工的为空
     */
    public record Payment(String kind, String channel, long amountMinor, Long at, String channelTradeNo,
                          String payDocumentNo, String confirmedBy, String confirmedByName, String paymentMethod,
                          String payEntry, String refundRoute, String operatorNo, String operatorName) {
        public Payment(String kind, String channel, long amountMinor, Long at, String channelTradeNo,
                       String payDocumentNo, String confirmedBy) {
            this(kind, channel, amountMinor, at, channelTradeNo, payDocumentNo, confirmedBy, null, null, null, null,
                    confirmedBy, null);
        }

        public Payment named(Map<String, String> names) {
            return new Payment(kind, channel, amountMinor, at, channelTradeNo, payDocumentNo, confirmedBy,
                    confirmedBy == null ? null : names.get(confirmedBy), paymentMethod, payEntry, refundRoute,
                    operatorNo, operatorNo == null ? null : names.get(operatorNo));
        }
    }

    /**
     * 门店订单的一笔收款。
     *
     * @param recordNo        收款记录号；作废、更正线下收款时用它。核对不过、没记进订单的刷卡为空
     * @param source          OFFLINE 店员记的 / STORE_COLLECT 收款码、付款链接、收款终端、储值 / ONLINE 顾客线上付
     * @param paymentMethod   线下的是 CASH / BANK_TRANSFER / EXTERNAL_POS / OTHER；其余是实际付款方式，不知道的为空
     * @param payEntry        收款入口，线下的为空
     * @param exceptionReason 异常收款的原因；多收（AMOUNT_MISMATCH）只有超出的部分不算这张单的
     * @param refundedMinor   从这一笔退掉多少；{@code returnedMinor} 是当异常收款退回的
     * @param operatorNo      收款人：记账的人，或发起收款的人；顾客自己付的为空。{@code operatorName} 没填过为空
     * @param voidable        这一笔现在能不能作废（更正同一条件）；只看单据状态，不看当前这个人有没有权限
     * @param version         作废、更正时原样带回
     */
    public record Receipt(String recordNo, String source, String paymentMethod, String payChannel, String payEntry,
                          String payOrderNo, long amountMinor, String currency, StoreReceiptStatus status,
                          String exceptionReason, long refundedMinor, long returnedMinor, Long at, String operatorNo,
                          String operatorName, boolean voidable, long version) {
    }

    /**
     * 操作纪录一行。
     *
     * @param label  中文原文，不随语言变
     * @param action 固定代号 {@code OrderLogAction}，端上按它翻译；加代号之前的旧行为空，那时显示 {@code label}
     * @param params 代号的可变参数，一律是原值字符串；没有就是空对象
     * @param operatorName 店里的人做的才有：在这家店填的姓名；没填过、查不到，或顾客、平台、系统做的为空
     */
    public record Operation(long at, String event, String fromStatus, String status, String label,
                            String operatorType, String operatorNo, String action, Map<String, String> params,
                            String operatorName) {

        public Operation named(String name) {
            return new Operation(at, event, fromStatus, status, label, operatorType, operatorNo, action, params, name);
        }
    }

    public record Invoice(String requestNo, String status, String titleType, String title, String invoiceNo,
                          Long issuedAt, long amountMinor) {
    }

    /** @param amountMinor 整笔应付；{@code payments} 里的金额是这张子单的 */
    public record PayGroup(int orderCount, long amountMinor) {
    }
}
