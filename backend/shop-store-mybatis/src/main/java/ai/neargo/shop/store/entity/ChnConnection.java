package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 渠道连接：门店与平台门店的对应，及其收款策略、对平台单的限制
 *
 * <p>表 {@code chn_connection}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("chn_connection")
public class ChnConnection extends BaseEntity {

    /** 渠道连接编号，业务唯一 */
    private String connectionNo;

    /** 商家经营主体编号 */
    private String entityNo;

    /** 本地门店编号 */
    private String storeNo;

    /** 所属渠道账号编号（chn_account） */
    private String accountNo;

    /** 渠道产品字典项编码（基础能力库统一字典，字典类型“渠道产品”），替代原 profile_no */
    private String channelProductCode;

    /** 平台侧门店编号 */
    private String externalStoreRef;

    /** 渠道门店键：渠道产品 + 平台门店编号归一后的唯一键，用于平台推单时定位连接 */
    private String channelStoreKey;

    /** 平台门店身份核验的回执编号 */
    private String identityReceiptRef;

    /** 平台门店身份最近一次核验通过时间 */
    private LocalDateTime identityVerifiedAt;

    /** 身份核验结果有效期截止，过期需重新核验 */
    private LocalDateTime identityValidUntil;

    /** 连接状态：PENDING 待核验 / ACTIVE 已连通 / SUSPENDED 暂停接单 / OFFLINE 已解除 */
    private String status;

    /** 平台单结算币种 */
    private String currency;

    /** 是否启用收款策略限制：1 启用 / 0 不限制 */
    private Integer collectPolicyEnabled;

    /** 是否接受平台代收款的单：1 接受 / 0 不接受 */
    private Integer allowPlatformCollected;

    /** 是否接受货到付款的单：1 接受 / 0 不接受 */
    private Integer allowCashOnDelivery;

    /** 单张平台单金额上限（最小货币单位） */
    private Long maxSingleMinor;

    /** 未结清平台单金额合计上限（最小货币单位） */
    private Long maxOutstandingMinor;

    /** 当前已占用的未结清额度（最小货币单位），接单时累加、结清时扣减 */
    private Long reservedMinor;

    /** 平台单额度预占的保留秒数，超时未接单即释放 */
    private Integer holdSeconds;
}
