package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 预约的资源命令：一次预约变更发给资源方的每条命令一行，记受理请求、回执、许可与终态；许可一经写入不再改
 *
 * <p>表 {@code ord_appointment_command}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("ord_appointment_command")
public class OrdAppointmentCommand extends BaseEntity {

    /** 所属经营主体 */
    private String entityNo;

    /** 门店编号 */
    private String storeNo;

    /** 预约单号 */
    private String appointmentNo;

    /** 所属的那次变更（ord_appointment_revision.change_no） */
    private String changeNo;

    /** 发给宿主的命令键：变更号 + 动作；同一变更同一动作只有一条 */
    private String requestKey;

    /** 命令动作：RESERVE 占位、CONFIRM 确认、REPLACE 替换、RELEASE 释放 */
    private String action;

    /** 发命令时预约单的版本（ord_appointment.version） */
    private Long sourceRevision;

    /** 受理请求原文：目标占位与版本、宿主侧期望版本、冻结的资源计划 */
    private String acceptPayload;

    /** 宿主受理后给的命令号；宿主问许可、对账按它找这一行 */
    private String commandNo;

    /** 宿主绑定的命令摘要 */
    private String commandHash;

    /** 资源计划摘要 */
    private String planHash;

    /** 宿主受理回执（绑定与结果）；恢复、对账按它核对 */
    private String receipt;

    /** 状态：SENT 已发待绑定、BOUND 已绑定待许可、PERMITTED 已许可、REFUSED 许可前拒绝、SUCCEEDED 宿主成功、REJECTED 宿主拒绝 */
    private String status;

    /** 许可或拒绝的决策号；一经写入不再改 */
    private String decisionNo;

    /** 许可时刻 */
    private LocalDateTime permittedAt;

    /** 许可有效截止；重放时原样答回，过期也一样 */
    private LocalDateTime validUntil;

    /** 答给宿主的来源闸门号（预约单号） */
    private String fenceNo;

    /** 答给宿主的闸门版本（这次变更的修订号） */
    private Long fenceRevision;

    /** 许可前拒绝或宿主拒绝的原因码 */
    private String rejectCode;

    /** 宿主终态回执摘要；有值即已对账，不再改 */
    private String resultHash;
}
