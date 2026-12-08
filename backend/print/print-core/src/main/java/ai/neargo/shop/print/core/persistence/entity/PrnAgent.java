package ai.neargo.shop.print.core.persistence.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 打印代理：门店里一台装了打印代理程序的电脑或安卓机，替本地连接的打印机收任务、回报回执；记配对、访问凭据摘要、会话代数、最后在线与状态。按 2026-11-28 设备出口决定（TDD-餐饮域迁移新库 §2.8），打印代理归打印域自己登记，不用平台或行业库的门店设备表
 *
 * <p>表 {@code prn_agent}（平台服务库 n_service）。由 {@code backend/scripts/gen-print-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prn_agent")
public class PrnAgent {

    /** 主键，自增 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 打印代理编号，业务主键 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String agentNo;

    /** 租户号 */
    private String tenantNo;

    /** 所属经营主体号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String entityNo;

    /** 所在门店号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String storeNo;

    /** 代理名称，如“收银台电脑” */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String name;

    /** 运行平台：WINDOWS / ANDROID / LINUX / MACOS */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String platform;

    /** 代理程序版本 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String softwareVersion;

    /** 代理声明的能力（可连的本地队列类型等），由服务端校验 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String capabilities;

    /** 状态：PAIRING 配对中 / ACTIVE 在用 / REVOKED 已吊销 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String status;

    /** 配对码的摘要，不存原值；配对成功后清空 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String enrollmentHash;

    /** 配对码有效期 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime enrollmentExpiresAt;

    /** 代理访问凭据的摘要，原值只在配对成功时下发一次，不存原值 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String credentialHash;

    /** 访问凭据版本，轮换或重新配对时加一 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer credentialVersion;

    /** 会话代数，每次代理开新会话加一；旧会话的请求按代数拒绝 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long sessionEpoch;

    /** 最后在线时刻 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime lastSeenAt;

    /** 吊销时刻 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime revokedAt;

    /** 乐观锁版本号，每次修改加 1；接口契约里的 expectedRevision 比的就是它 */
    @Version
    private Long version;

    /** 创建时间 */
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;

    /** 创建人 */
    @TableField(fill = FieldFill.INSERT)
    private String createdBy;

    /** 更新时间，每次修改自动更新 */
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedAt;

    /** 更新人 */
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private String updatedBy;
}
