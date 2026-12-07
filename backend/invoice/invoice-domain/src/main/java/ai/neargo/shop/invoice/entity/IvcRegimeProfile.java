package ai.neargo.shop.invoice.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** 主体开通的税制与开票通道（V1）。 */
@Getter
@Setter
@TableName("ivc_regime_profile")
public class IvcRegimeProfile {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String tenantNo;
    private String entityNo;
    /** TW_EGUI … */
    private String regimeCode;
    private String sellerTaxId;
    private String sellerName;
    private String gatewayCode;
    /** 密钥库引用：QR 金钥的 sec_secret_blob.id（归属 PLATFORM / INVOICE_QR_KEY / 本行 id） */
    private Long qrKeyRef;
    /** 过渡期：B10 写入的明文金钥（n_service V7）。只读，引用为空时才用；版本 B 删列 */
    private String qrAesKey;
    private String memberCarrierType;
    /** 付款成功后自动开立 */
    // 新库的非空列不带默认值（旧表有）：初值写在实体上，插入时由代码给出。
    private Boolean autoIssue = false;
    /** 服务商侧的商家代号（V5，鲸跃 officeid） */
    private String providerAccountCode;
    /** 密钥库引用：服务商账号与密码的 sec_secret_blob.id（归属 PLATFORM / INVOICE_PROVIDER / 本行 id） */
    private Long providerSecretRef;
    /** 过渡期：B10 写入的明文账号（n_service V7）。只读，引用为空时才用；版本 B 删列 */
    private String providerUser;
    /** 过渡期：B10 写入的明文密码（n_service V7）。只读；版本 B 删列 */
    private String providerPassword;
    /**
     * 不落库：这份配置是从开票通道账户行拼出来的时候，填那一行的 id —— 凭据的归属随之是通道账户
     * （INVOICE_CHANNEL_PROVIDER / INVOICE_CHANNEL_QR），见 {@code InvoiceProviderAccounts}
     */
    @TableField(exist = false)
    private Long channelAccountId;
    /** 上传暂停原因（V6）；空 = 未暂停 */
    private String providerHoldReason;
    /** 暂停时间（V6） */
    private LocalDateTime providerHeldAt;
    /** 本期剩余号码提醒值（V9） */
    private Integer rangeLowWater = 50;
    /** 余量不足 / 期末前自动向加值中心领号（V9） */
    private Boolean autoFetchRanges = false;
    /** 本期余量已报到的级别（V9），如 11512:LOW */
    private String rangeAlertKey;
    /** 已报过「下期号段未备」的期别（V9） */
    private String nextRangeAlertKey;
    /** 当前开票通道账户（由通道路由并入）；空 = 没有启用托管路由 */
    private String activeAccountNo;
    /** 路由版本，每次切换加一 */
    private Long routeVersion;
    /** 路由所在环境：TEST / PRODUCTION。一行只有一个环境的路由 */
    private String environment;
    /** ACTIVE / SUSPENDED */
    private String status;
    @TableField(fill = FieldFill.INSERT)
    private String createdBy;
    @TableField(fill = FieldFill.INSERT)
    private String updatedBy;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
