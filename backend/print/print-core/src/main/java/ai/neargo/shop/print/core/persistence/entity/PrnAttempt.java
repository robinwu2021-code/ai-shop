package ai.neargo.shop.print.core.persistence.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 打印投递记录：一个任务的每次发送一行，记结果与服务商返回码；服务商回调、主动查询、代理上报、人工确认的回执也各记一行，带来源与证据级别。发送行和回执行用类型区分
 *
 * <p>表 {@code prn_attempt}（平台服务库 n_service）。由 {@code backend/scripts/gen-print-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prn_attempt")
public class PrnAttempt extends BaseEntity {

    /** 所属经营主体号 */
    private String entityNo;

    /** 门店号 */
    private String storeNo;

    /** 投递记录号 */
    private String attemptNo;

    /** 记录类型：SEND 一次发送 / RECEIPT 一条回执 */
    private String attemptKind;

    /** 所属打印任务号 */
    private String jobNo;

    /** 回执行对应的发送行记录号；发送行为空 */
    private String sendAttemptNo;

    /** 任务内序号 */
    private Integer sequenceNo;

    /** 第几次发送 */
    private Integer attemptIndex;

    /** 目标打印机编号 */
    private String printerNo;

    /** 本地连接时代理投递的门店设备号 */
    private String agentNo;

    /** 旧版桥接执行方编号 */
    private String bridgeActorNo;

    /** 本次使用的打印机连接配置版本 */
    private Long connectionRevision;

    /** 本次提交使用的云打印凭据版本号（密钥库），不存明文 */
    private String credentialRef;

    /** 本次连接身份快照：适配器、账号、端点，不含密钥 */
    private String connectionSnapshot;

    /** 适配器版本 */
    private String adapterVersion;

    /** 通道侧任务号（旧） */
    private String channelJobNo;

    /** 服务商账号范围 */
    private String providerScope;

    /** 服务商返回的任务号 */
    private String providerJobId;

    /** 服务商账号 + 外部任务号的规范化摘要，用于回执匹配 */
    private String providerReferenceHash;

    /** 发送行状态：SUBMITTING 提交中 / ACCEPTED 已受理 / PRINTED 已打印 / FAILED 失败 / UNKNOWN 未知；回执行状态：PENDING 待处理 / APPLIED 已采纳 / IGNORED 已忽略 / CONFLICT 冲突 / UNMATCHED 未匹配 */
    private String status;

    /** 服务商返回码 */
    private String responseCode;

    /** 回执来源：CALLBACK 服务商回调 / QUERY 主动查询 / AGENT 代理上报 / MANUAL 人工确认 */
    private String sourceType;

    /** 回执来源范围（哪个账号或代理） */
    private String sourceScope;

    /** 来源回执标识或规范摘要，同一回执只记一次 */
    private String sourceReceiptKey;

    /** 回执报告的打印结果 */
    private String reportedStatus;

    /** 证据级别：DEVICE_CONFIRMED 设备确认 / PROVIDER_CONFIRMED 服务商确认 / MANUAL_CONFIRMED 人工确认 */
    private String evidenceLevel;

    /** 来源侧序号，用于判断回执先后 */
    private Long sourceSequence;

    /** 回执所述事件发生时刻 */
    private LocalDateTime sourceOccurredAt;

    /** 收到回执时刻 */
    private LocalDateTime receivedAt;

    /** 回执原文摘要 */
    private String payloadHash;

    /** 脱敏后的回执内容 */
    private String sanitizedPayload;

    /** 回执处理错误码 */
    private String processError;

    /** 回执处理时刻 */
    private LocalDateTime processedAt;

    /** 发送开始时刻 */
    private LocalDateTime startedAt;

    /** 提交给服务商时刻 */
    private LocalDateTime submittedAt;

    /** 服务商受理时刻 */
    private LocalDateTime acceptedAt;

    /** 观测到结果的时刻 */
    private LocalDateTime resultObservedAt;

    /** 下次主动查询结果的时刻 */
    private LocalDateTime nextQueryAt;

    /** 结束时刻 */
    private LocalDateTime finishedAt;

    /** 最近错误码 */
    private String lastErrorCode;

    /** 结果摘要 */
    private String resultSummary;
}
