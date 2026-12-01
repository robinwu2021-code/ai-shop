package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 渠道账号：商家在某个平台产品上的账号与当前授权状态，凭据在密钥库；一个账号下挂多家店
 *
 * <p>表 {@code chn_account}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("chn_account")
public class ChnAccount extends BaseEntity {

    /** 渠道账号编号，业务唯一 */
    private String accountNo;

    /** 商家经营主体编号 */
    private String entityNo;

    /** 渠道产品字典项编码（基础能力库统一字典，字典类型“渠道产品”），替代原 profile_no */
    private String channelProductCode;

    /** 商家在平台上的账号或开发者应用编号 */
    private String externalAccountRef;

    /** 账号显示名，便于商家区分多个账号 */
    private String accountName;

    /** 授权凭据在密钥库中的密钥编号（令牌本身不落业务表） */
    private String secKeyId;

    /** 当前授权的取得时间 */
    private LocalDateTime authorizedAt;

    /** 当前授权到期时间，到期前需续期 */
    private LocalDateTime authExpiresAt;

    /** 平台授予的权限范围，逗号分隔 */
    private String authScopes;

    /** 账号授权状态：PENDING 待授权 / ACTIVE 已授权 / EXPIRED 授权过期 / REVOKED 已被解除授权 / DISABLED 商家停用 */
    private String status;
}
