package ai.neargo.shop.spi.trade;

import ai.neargo.shop.event.DomainEvent;

import java.util.List;

/** 交易域对外发布的事件。**载荷自带消费方所需字段**，消费方不回查主表 —— 回查会引入时序问题（事件到达时主表可能已被后续操作改写）。 */
public final class OrderEvents {

    private OrderEvents() {}

    public static final String AGG_ORDER = "ORDER";
    public static final String AGG_SUB_ORDER = "SUB_ORDER";

    /** 门店订单聚合（订单改造 K2、K5）：{@code aggregateId} 是门店订单号 */
    public static final String AGG_STORE_ORDER = "STORE_ORDER";

    /**
     * 门店订单付清（订单状态机 P1；订单改造 K2）。带 {@code caller}，行业（餐饮、美业）按它认领自己的单（K5）。
     * 与 {@link SubOrderPaid} 并存，旧消费方不动。
     *
     * @param userNo   买家的顾客号，散客为空。柜台单的 {@link OrderPaid} 仍为空：那条会给买家发「凭取货码自提」
     * @param memberNo 选了会员、但他没有顾客账号时才有：没有顾客号，只能按会员号认他。其余为空
     */
    public record StoreOrderPaid(String storeOrderNo, String payGroupNo, String caller, String entityNo,
                                 String storeNo, long payAmount, String payChannel, String userNo,
                                 String currency, Long paidAt, String memberNo) implements DomainEvent {

        public StoreOrderPaid(String storeOrderNo, String payGroupNo, String caller, String entityNo, String storeNo,
                              long payAmount, String payChannel, String userNo, String currency, Long paidAt) {
            this(storeOrderNo, payGroupNo, caller, entityNo, storeNo, payAmount, payChannel, userNo, currency, paidAt,
                    null);
        }

        @Override public String aggregateType() { return AGG_STORE_ORDER; }
        @Override public String aggregateId() { return storeOrderNo; }
        @Override public String eventType() { return "STORE_ORDER_PAID"; }
    }

    /** 门店订单取消（P2、P3、P4、O12）。{@code reason} 为取消原因原文，可空 */
    public record StoreOrderCancelled(String storeOrderNo, String payGroupNo, String caller, String entityNo,
                                      String storeNo, String event, String reason) implements DomainEvent {
        @Override public String aggregateType() { return AGG_STORE_ORDER; }
        @Override public String aggregateId() { return storeOrderNo; }
        @Override public String eventType() { return "STORE_ORDER_CANCELLED"; }
    }

    /**
     * 门店订单退款落帐（每个退款单号一次）。{@code full}：累计已退完，门店订单已转 REFUNDED（O10）。
     * 带着付清时的金额与时间：退款先于付清事件被处理时，消费方不必等另一条。后加的字段都用包装类型：升级前排队的事件没有它们。
     *
     * @param refundNo      这一笔钱的退款号。一次退款可能拆成几笔（现金一笔、刷卡一笔），每笔一条事件
     * @param refundOrderNo 这笔钱属于哪一次退款，与 {@code IndustryOrderRefundPort.View#refundNo} 同一个号：行业侧据此认出
     *                      是不是自己发起的。直接在终端或收款记录上退的、终端结果比退款单先到的为空
     * @param lines         整单退完时，没按行退过的那些份；没退完的为 null —— 只按金额退，说不清是哪几份
     * @param memberNo      同 {@link StoreOrderPaid}
     */
    public record StoreOrderRefunded(String storeOrderNo, String payGroupNo, String caller, String entityNo,
                                     String storeNo, String refundNo, long refundMinor, long refundedMinorTotal,
                                     boolean full, String userNo, String currency, Long payAmount,
                                     Long paidAt, String refundOrderNo, List<RefundedLine> lines, String memberNo)
            implements DomainEvent {

        public StoreOrderRefunded(String storeOrderNo, String payGroupNo, String caller, String entityNo,
                                  String storeNo, String refundNo, long refundMinor, long refundedMinorTotal,
                                  boolean full, String userNo, String currency, Long payAmount, Long paidAt) {
            this(storeOrderNo, payGroupNo, caller, entityNo, storeNo, refundNo, refundMinor, refundedMinorTotal, full,
                    userNo, currency, payAmount, paidAt, null, null, null);
        }

        @Override public String aggregateType() { return AGG_STORE_ORDER; }
        @Override public String aggregateId() { return storeOrderNo; }
        @Override public String eventType() { return "STORE_ORDER_REFUNDED"; }
    }

    /**
     * 随整单退款一起退掉的一行。
     *
     * @param sourceBatchNo      行业结帐单这一行来自哪一批，其余为空
     * @param sourceComponentRef 行业建单时给这一行的编号
     * @param quantity           退掉的份数：买的减去之前按行退过的
     * @param amountMinor        这几份的实付；按店里最小退款单位取整、部分金额先退过时，各行合计不一定等于这次退的钱
     */
    public record RefundedLine(long orderItemId, String sourceBatchNo, String sourceComponentRef, String skuNo,
                               int quantity, long amountMinor) {
    }

    /** 下单成功。消费方：marketing(核销券) · message(发提醒) · risk(行为画像)。 */
    public record OrderCreated(
            String orderNo, String userNo, List<String> subOrderNos, long payAmount)
            implements DomainEvent {
        @Override
        public String aggregateType() {
            return AGG_ORDER;
        }

        @Override
        public String aggregateId() {
            return orderNo;
        }

        @Override
        public String eventType() {
            return "ORDER_CREATED";
        }
    }

    /** 支付成功。消费方：settle(生成结算单) · fulfillment(建履约任务) · message。 */
    public record OrderPaid(String orderNo, String userNo, long payAmount, String payChannel)
            implements DomainEvent {
        @Override
        public String aggregateType() {
            return AGG_ORDER;
        }

        @Override
        public String aggregateId() {
            return orderNo;
        }

        @Override
        public String eventType() {
            return "ORDER_PAID";
        }
    }

    /**
     * 子订单完成（核销/确认收货）。消费方：product(可写评价) · settle(解冻计时) · report。 粒度是子订单而不是主单 ——
     * 一次下单跨三家商家，三家各自完成，各自结算。
     */
    /**
     * 子单走到终态。
     *
     * @param fulfillment 履约方式（{@code STORE_PICKUP} / {@code MERCHANT_DELIVERY} / {@code
     *     EXPRESS}）。**消费方靠它分文案** —— 自提是「已取货」，商家配送是「已送达」，快递是「已签收」。 不带这个字段的话三条链会共用一句「已取货」，
     *     而收到快递的人根本没去过任何自提点。
     */
    /**
     * 已发货 / 开始配送。**这是履约链上此前完全没有通知的一环**： {@code MerchantOrderService#ship} 与 {@code #delivered}
     * 都不发事件 （路径写成通配会把 Javadoc 注释提前截断，别这么写）， 于是买家从下单到收货，商家配送与快递这两条链一条消息都收不到 （2026-09-29
     * 查证：线上真实成交全走商家配送，自提零使用）。
     *
     * @param fulfillment 履约方式
     * @param expressCompany 快递公司码（自送为 null）
     * @param expressNo 快递单号（自送为 null）—— <b>单号是这条通知的全部价值</b>， 没有它，「已发货」只说了一件买家本来就在等的事
     */
    public record SubOrderShipped(
            String subOrderNo,
            String orderNo,
            String merchantNo,
            String userNo,
            String fulfillment,
            String expressCompany,
            String expressNo,
            String sourceShipmentNo,
            Long sourceShipmentVersion)
            implements DomainEvent {
        /**
         * Old publishers remain compatible; new shipping freezes the immutable source generation.
         */
        public SubOrderShipped(
                String subOrderNo,
                String orderNo,
                String merchantNo,
                String userNo,
                String fulfillment,
                String expressCompany,
                String expressNo) {
            this(
                    subOrderNo,
                    orderNo,
                    merchantNo,
                    userNo,
                    fulfillment,
                    expressCompany,
                    expressNo,
                    null,
                    null);
        }

        @Override
        public String aggregateType() {
            return AGG_SUB_ORDER;
        }

        @Override
        public String aggregateId() {
            return subOrderNo;
        }

        @Override
        public String eventType() {
            return "SUB_ORDER_SHIPPED";
        }
    }

    /** Buyer promise changed before hand-off; order and freight amounts remain unchanged. */
    public record SubOrderFulfillmentChanged(
            String subOrderNo,
            String orderNo,
            String userNo,
            String merchantNo,
            String storeNo,
            String previous,
            String current,
            String reason)
            implements DomainEvent {
        @Override
        public String aggregateType() {
            return AGG_SUB_ORDER;
        }

        @Override
        public String aggregateId() {
            return subOrderNo;
        }

        @Override
        public String eventType() {
            return "SUB_ORDER_FULFILLMENT_CHANGED";
        }
    }

    public record SubOrderCompleted(
            String subOrderNo, String orderNo, String merchantNo, String userNo, String fulfillment)
            implements DomainEvent {
        @Override
        public String aggregateType() {
            return AGG_SUB_ORDER;
        }

        @Override
        public String aggregateId() {
            return subOrderNo;
        }

        @Override
        public String eventType() {
            return "SUB_ORDER_COMPLETED";
        }
    }

    /**
     * 子订单支付成功（按商家粒度）。消费方：message（B 端「新订单」提醒，B-N-1）。
     *
     * <p>与 {@link OrderPaid}（主单粒度）并存而不是取代：结算/履约要的是主单事实， 而商家通知天然是子单粒度 —— 跨商家合单支付时，每家只该被自己的那单吵到。
     *
     * @param offline 收银机断网时卖的、事后补传的单：报表照样要重算，但不提醒「来新单」
     */
    public record SubOrderPaid(
            String subOrderNo,
            String orderNo,
            String entityNo,
            String storeNo,
            String userNo,
            long payAmount,
            boolean offline)
            implements DomainEvent {
        public SubOrderPaid(String subOrderNo, String orderNo, String entityNo, String storeNo, String userNo, long payAmount) {
            this(subOrderNo, orderNo, entityNo, storeNo, userNo, payAmount, false);
        }

        @Override
        public String aggregateType() {
            return AGG_SUB_ORDER;
        }

        @Override
        public String aggregateId() {
            return subOrderNo;
        }

        @Override
        public String eventType() {
            return "SUB_ORDER_PAID";
        }
    }

    /**
     * 门店销售单在终端上被撤销 / 退款（P3 刷卡任务书 S-8，near-pay {@code REFUND_SUCCEEDED} 回查确认后）。每个退款单号发一次。
     *
     * <p>{@code full}：累计退完实收，子单已置 REFUNDED。发票联动（当期作废、跨期折让）<b>尚无消费者</b>：
     * 发票模块还没有「退款 → 作废 / 折让」的自动处理，这条事件就是待处理记录，接上前由人工按它处理。
     *
     * @param kind VOID 请款前撤销 / REFUND 请款后退款（契约 §3.2）
     */
    public record SubOrderRefunded(
            String subOrderNo,
            String orderNo,
            String entityNo,
            String storeNo,
            String payOrderNo,
            String refundNo,
            long refundMinor,
            long refundedMinorTotal,
            boolean full,
            String kind)
            implements DomainEvent {
        @Override
        public String aggregateType() {
            return AGG_SUB_ORDER;
        }

        @Override
        public String aggregateId() {
            return subOrderNo;
        }

        @Override
        public String eventType() {
            return "SUB_ORDER_REFUNDED";
        }
    }

    /**
     * 售后申请提交。消费方：message（B 端提醒，B-N-2）。 <b>发布时机在申请落库之后、任何审核动作之前</b> —— 商家越早看到越可能协商解决，
     * 拖到平台介入时双方都已经在气头上。
     *
     * <p><b>{@code storeNo} 是 2026-10-10 补的</b>（用户订正：售后与评价的开关也基于门店）。 没有它，通知只能按主体级开关发 ——
     * 而那意味着「福田店关掉售后提醒」会连带 把粮油店的也关掉。历史 payload 里这一格是 null，消费侧据此回落到只走平台总闸。
     */
    public record AfterSaleApplied(
            String afterSaleNo,
            String subOrderNo,
            String entityNo,
            String storeNo,
            String userNo,
            String type,
            long refundMinor)
            implements DomainEvent {
        @Override
        public String aggregateType() {
            return "AFTER_SALE";
        }

        @Override
        public String aggregateId() {
            return afterSaleNo;
        }

        @Override
        public String eventType() {
            return "AFTER_SALE_APPLIED";
        }
    }

    /**
     * 到货：自提点把一批子订单标记为「可来取货」。消费方：message（到货通知，C-FF-02）。
     *
     * <p><b>按 userNo 聚合发布</b>，不是一个子订单一个事件：一次到货登记通常是一车货， 同一个买家在这批里有三单的话，逐单发事件会让他收到三条「到货了」——
     * 到货通知是全链路最重要的一条触达，恰恰最不能被自己刷成噪音。
     */
    public record SubOrdersArrived(String userNo, String pickupNo, List<String> subOrderNos)
            implements DomainEvent {
        @Override
        public String aggregateType() {
            return AGG_SUB_ORDER;
        }

        @Override
        public String aggregateId() {
            return subOrderNos == null || subOrderNos.isEmpty() ? "" : subOrderNos.getFirst();
        }

        @Override
        public String eventType() {
            return "ORDER_ARRIVED";
        }
    }

    /**
     * 售后退款完成。消费方：settle（账务冲销）、product（库存回补）、user（商家评分）。 <b>发布时机在退款成功之后</b> ——
     * 提前发的话，下游会按「已退款」处理一笔还没退成的钱。
     */
    /**
     * 售后有结果了 —— 商家驳回，或者同意了但要先把货寄回来。
     *
     * <p><b>这两件都是「买家正在等的结果」</b>，而此前一条通知都没有： {@code AfterSaleServiceImpl#reject} 与 {@code #approve}
     * 的退货分支都不发事件。 被驳回的人不知道自己被驳回了，该寄回的人不知道要寄 —— 而后者有时限， 不寄会被 {@code AfterSaleTimeoutJob} 自动关单（那条时效
     * 2026-09-27 才加上）。
     *
     * @param decision {@link #REJECTED} / {@link #RETURN_WAIT}
     * @param remark 商家的说明。驳回时**必须说出理由**， 否则买家只看到「被拒了」而不知道下一步能做什么
     */
    public record AfterSaleDecided(
            String afterSaleNo, String subOrderNo, String userNo, String decision, String remark)
            implements DomainEvent {

        /** 商家驳回。 */
        public static final String REJECTED = "REJECTED";

        /** 同意退货退款，等买家寄回。 */
        public static final String RETURN_WAIT = "RETURN_WAIT";

        @Override
        public String aggregateType() {
            return "AFTER_SALE";
        }

        @Override
        public String aggregateId() {
            return afterSaleNo;
        }

        /** <b>按结果给事件类型</b>：驳回与待寄回是两件不同的事， 运营可能想给它们不同的通道，场景×通道表里要能分别开关。 */
        @Override
        public String eventType() {
            return REJECTED.equals(decision) ? "AFTER_SALE_REJECTED" : "AFTER_SALE_RETURN_WAIT";
        }
    }

    /** 售后退款到账。{@code full}：这张门店订单已全部退完；付清金额、时间与 {@code memberNo} 同 {@link StoreOrderRefunded} */
    public record AfterSaleRefunded(
            String afterSaleNo, String subOrderNo, String userNo, long refundMinor, String entityNo,
            String storeNo, Boolean full, String currency, Long payAmount, Long paidAt, String memberNo)
            implements DomainEvent {

        public AfterSaleRefunded(String afterSaleNo, String subOrderNo, String userNo, long refundMinor,
                                 String entityNo, String storeNo, Boolean full, String currency, Long payAmount,
                                 Long paidAt) {
            this(afterSaleNo, subOrderNo, userNo, refundMinor, entityNo, storeNo, full, currency, payAmount, paidAt,
                    null);
        }

        @Override
        public String eventType() {
            return "AFTER_SALE_REFUNDED";
        }

        @Override
        public String aggregateType() {
            return "AFTER_SALE";
        }

        @Override
        public String aggregateId() {
            return afterSaleNo;
        }
    }
}
