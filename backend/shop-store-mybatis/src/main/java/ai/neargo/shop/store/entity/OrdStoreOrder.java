package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDate;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 商家订单：属于某个商家的那部分，记金额、优惠、履约方式、状态、来源（自有、渠道及外部单号）
 *
 * <p>表 {@code ord_store_order}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("ord_store_order")
public class OrdStoreOrder extends BaseEntity {

    /** 商家订单号，全局唯一 */
    private String storeOrderNo;

    /** 所属支付单号；先吃后付未结账时为空 */
    private String payGroupNo;

    /** 下单顾客的用户编号；临客为空 */
    private String userNo;

    /** 商家主体编号，结算按它归集 */
    private String entityNo;

    /** 商家名称快照 */
    private String entityName;

    /** 履约方式：EXPRESS 快递、MERCHANT_DELIVERY 商家自送、STORE_PICKUP 到店自提、NEIGHBOR_PICKUP 邻里自提、DINE_IN 堂食、CHANNEL_DELIVERY 外部平台配送、STORE_VERIFY 到店核销服务 */
    private String fulfillment;

    /** 自提点编号（自提类履约） */
    private String pickupNo;

    /** 下单所选收货地址编号（收货信息另有快照字段） */
    private String addressId;

    /** 流量归属，下单时固化：MERCHANT_OWNED 商家自有、PLATFORM 平台引流；佣金按它分档 */
    private String trafficSource;

    /** 商品金额（分） */
    private Long goodsAmount;

    /** 运费（分） */
    private Long freightAmount;

    /** 优惠合计（分） */
    private Long discountAmount;

    /** 本商家订单应付（分） */
    private Long payAmount;

    /** 门店订单状态：WAIT_PAY 待付款、WAIT_FULFILL 已付款待履约、FULFILLING 履约中、COMPLETED 已完成（门店销售单付清即完成）、CANCELLED 已取消、CLOSED 售后关闭（旧值，暂无写入）、REFUNDED 已全额退款；旧行可能是同义的短写 TO_PAY、TO_FULFILL */
    private String status;

    /** 下单渠道：STORE 门店、ONLINE 自家线上、PLATFORM 外部平台；建单时写定 */
    private String orderChannel;

    /** 付款状态（页面用，不参与状态机）：UNPAID、PAID、PARTIAL_REFUNDED、REFUNDED、CANCELLED、PLATFORM_PAID */
    private String payState;

    /** 待付款的子阶段：NONE 普通、POINTS_PENDING 等积分确认、OFFLINE 等线下付款；付清后为 NONE */
    private String payStage;

    /** 履约状态（页面用）：NONE 门店单、NEW、PREPARING、READY_PICKUP、READY_SHIP、READY_COURIER、DELIVERING、DONE、CANCELLED */
    private String progress;

    /** 付款方式摘要：CARD、QR、LINK、CASH，分次用 + 连接 */
    private String paySummary;

    /** 启动结帐时间；列表排序、按日期筛 */
    private LocalDateTime checkoutAt;

    /** 币种，ISO 4217 代码 */
    private String currency;

    /** 付款成功时间（毫秒时间戳） */
    private Long paidAt;

    /** 付款截止时间（毫秒时间戳），超过自动取消 */
    private Long payDeadlineAt;

    /** 应付金额封存时间（毫秒时间戳）：发起收款后禁止改价 */
    private Long payableSealedAt;

    /** 下单端：MP_WECHAT、MP_ALIPAY、IOS、ANDROID、H5、POS */
    private String payScene;

    /** 收款依据来源：PAY_DOMAIN 支付库回执、MERCHANT_DECLARED 商家自报线下收款 */
    private String receiptProvenance;

    /** 线下收款的确认人（B 端操作员编号） */
    private String offlineConfirmedBy;

    /** 线下收款的确认时间（毫秒时间戳） */
    private Long offlineConfirmedAt;

    /** 客户端（POS/小程序）生成的本地单号，用于对账与离线补传 */
    private String clientOrderNo;

    /** 开票时机：ON_PAID 付款即开、MANUAL 手动开、LATER 稍后开；空表示跟门店开票设定 */
    private String invoiceTiming;

    /** 这张门店订单替代的原门店订单号（原单刷卡结果不明、另开新单） */
    private String replacesStoreOrderNo;

    /** 建单操作号：零售为建单幂等键的摘要，同一操作只建一张单（订单改造 K3，从 ord_pay_group 搬来） */
    private String operationNo;

    /** 是否已接入积分抵扣/发放计算：1 是、0 否 */
    private Integer pointsIntegrated;

    /** 取货/核销码，支付成功后生成 */
    private String verifyCode;

    /** 顾客下单备注 */
    private String remark;

    /** 店内备注，商家填写，顾客看不到 */
    private String storeRemark;

    /** 自提点名称快照 */
    private String pickupName;

    /** 平台承担的优惠（分） */
    private Long discountPlatform;

    /** 商家承担的优惠（分） */
    private Long discountMerchant;

    /** 称重差价合计（分），为各订单行差价之和；正为补款、负为退款 */
    private Long weighAdjustMinor;

    /** 预约履约的开始时间（毫秒时间戳） */
    private Long appointmentAt;

    /** 参团下单时的团号，限定邻里自提的核销范围 */
    private String groupNo;

    /** 快递单号，发货后才有 */
    private String expressNo;

    /** 下单人昵称快照，供团长分拣、核销时辨认 */
    private String buyerNickname;

    /** 是否已评价：1 已评、0 未评（一单一评） */
    private Integer reviewed;

    /** 本单抵扣的积分数（平台内部，不下发商家端）；积分账在账务结算库 */
    private Integer pointsDeduct;

    /** 本单积分抵扣金额（分），上限为券后金额 30%，运费不参与 */
    private Long pointsDeductMinor;

    /** 本单积分是否已发放：1 已发、0 未发 */
    private Integer pointsGranted;

    /** 本单发放积分对应的费用（分），发放时算定、结算时扣 */
    private Long pointsFeeMinor;

    /** 商家实收（分）= 订单金额 − 通道费 − 佣金 − 履约服务费 − 积分服务费，不减积分抵扣 */
    private Long merchantRecvMinor;

    /** 支付通道手续费（分），按顾客实付计 */
    private Long channelFeeMinor;

    /** 平台佣金（分），费率按流量归属分档、下单时快照 */
    private Long commissionMinor;

    /** 履约服务费（分），自提单付给承接方，非自提为 0 */
    private Long serviceFeeMinor;

    /** 履约门店编号 */
    private String storeNo;

    /** 核销后是否必须买家确认收货才能完成：1 是、0 否 */
    private Integer requireBuyerConfirm;

    /** 收件人姓名快照 */
    private String receiverName;

    /** 收件人手机号快照（完整号，下发时按履约方式脱敏） */
    private String receiverPhone;

    /** 收货地址快照（省市区 + 详细），自提为空 */
    private String receiverAddress;

    /** 下单时顾客所属社区编号，社区数据权限的锚点 */
    private String communityNo;

    /** 占用的预约时段编号；空表示商家未开时段 */
    private String appointmentSlotNo;

    /** 预约名额释放时间（毫秒时间戳）；非空表示名额已归还 */
    private Long appointmentReleasedAt;

    /** 下单时自提点的承接方编号，佣金归属依据 */
    private String pickupOwnerRef;

    /** 下单时承接自提的门店编号（门店型自提点） */
    private String pickupOwnerStoreNo;

    /** 集单下单时的期号 */
    private String periodNo;

    /** 提货日 YYYY-MM-DD；空表示沿用下单日 */
    private String arriveDate;

    /** 快递公司编码，如 SF 顺丰、ZTO 中通，与快递单号成对 */
    private String expressCompany;

    /** 商家开始备货时间（毫秒时间戳） */
    private Long preparedAt;

    /** 订单完成时间（毫秒时间戳），售后期从此起算 */
    private Long completedAt;

    /** 已备好时间（线上订单）；算 progress 的 READY_* 用 */
    private LocalDateTime readyAt;

    /** 已退总额（分，含运费） */
    private Long refundedMinor;

    /** 退款进度：NONE 未退、PARTIAL 部分退、FULL 全额退，与订单状态正交 */
    private String refundProgress;

    /** 进行中的售后单号；空表示可发起新售后 */
    private String openAfterSaleNo;

    /** 收件人称呼快照：MR 先生、MS 女士、UNSPECIFIED 未指定 */
    private String receiverSalutation;

    /** 库存扣减口径：1 付款时扣、2 交付时扣 */
    private Integer inventoryLifecycleVersion;

    /** 行业业务费（分），如服务费、餐位费，独立于平台佣金 */
    private Long feeMinor;

    /** 履约由谁判定：空 旧口径、SERVICE_EXECUTION 按服务执行单元汇总 */
    private String fulfillmentAuthority;

    /** 生成本单的结账操作号，不可变 */
    private String sourceOperationNo;

    /** 受理方式：LEGACY_FUNDED 顾客自助下单、经平台收款（默认）；MANUAL_OFFLINE 商家代客录入（美业柜台等），线下收款；STORE_SALE 门店销售单（Pocket 收银台）；CHANNEL 外部渠道导入 */
    private String admissionKind;

    /** 顾客类型：USER 平台用户（默认）、GUEST 非会员顾客（代客录入时留了联系方式）、WALK_IN 门店散客（门店销售单）、CHANNEL 外部渠道的顾客 */
    private String customerKind;

    /** 临客编号 */
    private String guestNo;

    /** 顾客身份修订号 */
    private Long identityRevision;

    /** 所属行业：RETAIL 零售、FOOD 餐饮、BEAUTY 美业 */
    private String caller;

    /** 订单类型：NORMAL 业务订单（有商品、服务或结账单）、QUICK_PAY 快捷支付（只输金额收款）、DINE_BATCH 堂食一次下单（加菜一次一单，钱由结账单收）；SERVICE_USE 预留给卡项服务核销单，暂无写入 */
    private String orderKind;

    /** 订单来源：SELF 自有、MEITUAN、ELEME、DOUYIN 等外部渠道 */
    private String sourceSystem;

    /** 外部渠道的订单号；自有订单为空 */
    private String channelOrderNo;

    /** 外部渠道订单的最新修订号 */
    private String externalRevision;

    /** 外部渠道原始回执的存储引用（文件或对象存储地址） */
    private String externalReceiptRef;

    /** 所属到店单号（堂食、到店服务）；先吃后付靠它关联支付单 */
    private String visitNo;

    /** 归属营业日 */
    private LocalDate businessDate;

    /** 付款方式：PREPAY 先付后享、POSTPAY 先享后付 */
    private String payMode;

    /** 计划出餐/交付时间（预点、预约到店用） */
    private LocalDateTime scheduledAt;

    /** 来源购物车编号 */
    private String cartNo;

    /** 下单所用的报价编号 */
    private String quoteNo;

    /** 代客下单的操作员编号；顾客自助为空 */
    private String operatorNo;

    /** 商家受理（接单）时间 */
    private LocalDateTime acceptedAt;

    /** 卡项服务核销单的服务发生日 */
    private LocalDate serviceDate;

    /** 订单取消原因 */
    private String cancelReason;

    /** 扣减库存的归属方：STORE 门店、WAREHOUSE 仓、CHANNEL 渠道 */
    private String inventoryOwner;

    /** 后付点菜单的建单幂等键 */
    private String dineIdemKey;
}
