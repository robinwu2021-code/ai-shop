package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 打印事实：业务到达终态时冻结的一份凭证内容（订单小票、退款单、发票证明联等），之后补打都用这一份，不按当前数据重算；打印服务只引用事实号
 *
 * <p>表 {@code biz_print_fact}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("biz_print_fact")
public class BizPrintFact extends BaseEntity {

    /** 所属经营主体号 */
    private String entityNo;

    /** 门店号 */
    private String storeNo;

    /** 打印事实编号，业务唯一；打印请求只引用它 */
    private String printFactNo;

    /** 订单号（订单来源时有值） */
    private String payGroupNo;

    /** 子订单号；订单小票按子单冻结，不含其他门店明细 */
    private String storeOrderNo;

    /** 来源业务类型：ORDER 订单 / PAYMENT 收款 / AFTER_SALE 售后退款 / STORED_VALUE 储值 / QUEUE 排队 / INVOICE 发票证明联 */
    private String sourceType;

    /** 来源业务单号 */
    private String sourceNo;

    /** 业务终态事实的规范身份摘要（如支付确认 + 子单、发票号 + 开立／作废），同一事实只冻结一份 */
    private String sourceFactKey;

    /** 收据意图键：同一次收据意图只能分配一个收据场景 */
    private String receiptIntentKey;

    /** 冻结时业务单的版本 */
    private String bizRevision;

    /** 打印场景，如 ORDER_PAID 已付款小票 / INVOICE_PROOF 发票证明联 */
    private String scene;

    /** 触发时点，如 PAID 已付款 / ACCEPTED 已接单 / ISSUED 已开立 */
    private String triggerType;

    /** 凭证数据合同版本 */
    private Integer payloadSchemaVersion;

    /** 业务事实发生时刻 */
    private LocalDateTime sourceOccurredAt;

    /** 冻结的凭证字段（商品、金额、收款分配等），补打一律用它，不按当前数据重算 */
    private String snapshot;

    /** 冻结内容摘要 */
    private String snapshotHash;

    /** 可打印性：READY 可渲染 / BLOCKED 暂不能渲染（事实已留存不等于可打） */
    private String printability;

    /** 不能渲染的原因码 */
    private String blockCode;

    /** 脱敏诊断信息，如不支持的金额组成；不伪造默认金额 */
    private String diagnostics;
}
