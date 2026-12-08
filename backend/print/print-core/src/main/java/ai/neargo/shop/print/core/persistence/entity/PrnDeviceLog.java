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
 * 设备日志：打印机和打印代理的事件，一行一个，只增不改——发现、登记、确认、改配置、换地址、换绑、启停、上下线、健康变化、探测、测试页、熔断、配对、会话、凭据轮换、吊销、版本变化、日志上传；保留 90 天。投递明细在 prn_attempt，人工操作审计在 sys_audit_log
 *
 * <p>表 {@code prn_device_log}（平台服务库 n_service）。由 {@code backend/scripts/gen-print-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prn_device_log")
public class PrnDeviceLog {

    /** 主键，自增 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 租户号 */
    private String tenantNo;

    /** 所属经营主体号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String entityNo;

    /** 门店号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String storeNo;

    /** 日志编号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String logNo;

    /** 对象：PRINTER 打印机 / AGENT 打印代理 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String subjectType;

    /** 打印机编号（对象为打印机时） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String printerNo;

    /** 打印代理编号（代理事件，或打印机所属代理） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String agentNo;

    /** 事件：DISCOVERED 发现 / REGISTERED 登记 / CONFIRMED 确认启用 / IGNORED 忽略 / CONFIG_CHANGED 改配置 / ADDRESS_CHANGED 地址变化 / REBOUND 换绑代理 / PAUSED 暂停 / RESUMED 恢复 / RETIRED 停用 / ONLINE 上线 / OFFLINE 离线 / HEALTH_CHANGED 健康变化 / PROBED 探测 / TEST_PRINTED 测试页 / BREAKER_OPENED 熔断打开 / BREAKER_CLOSED 熔断恢复 / PAIRED 配对 / SESSION_OPENED 新会话 / CREDENTIAL_ROTATED 凭据轮换 / REVOKED 吊销 / VERSION_CHANGED 版本变化 / LOG_UPLOADED 上传日志 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String eventType;

    /** 变化前状态（管理或健康状态） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String fromStatus;

    /** 变化后状态 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String toStatus;

    /** 原因码，如 PAPER_OUT 缺纸、COVER_OPEN 开盖、HEARTBEAT_TIMEOUT 心跳超时、PROBE_REQUESTED 待探测 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String reasonCode;

    /** 来源：AGENT 代理上报 / CALLBACK 服务商回调 / QUERY 主动查询 / OPERATOR 人工 / SYSTEM 系统任务 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String source;

    /** 人工操作时的操作者编号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String operatorRef;

    /** 当时的打印机连接配置版本 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long connectionRevision;

    /** 打印代理会话代数 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long sessionEpoch;

    /** 打印代理程序版本（代理事件） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String softwareVersion;

    /** 探测、测试页、查询的耗时（毫秒） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer elapsedMs;

    /** 脱敏详情：发现时的型号、地址、能力猜测，健康原文码，上传日志的文件引用等；不含凭据与小票内容 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String detail;

    /** 链路号，对应应用日志 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String traceId;

    /** 事件发生时刻（设备侧时间按服务端接收时刻校正） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime occurredAt;

    /** 乐观锁版本号，每次修改加 1 */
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
