package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 预约修订：每次改约一行，记当时的时间、人数、内容和对应的占用；未确认的草稿也是一版
 *
 * <p>表 {@code ord_appointment_revision}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("ord_appointment_revision")
public class OrdAppointmentRevision extends BaseEntity {

    /** 商家主体编号（业务发生时的主体快照，不等于账号或支付商户号） */
    private String entityNo;

    /** 预约单号；新约未确认的草稿可为空 */
    private String appointmentNo;

    /** 修订版本号，同一预约单内递增 */
    private Long arrangementRevision;

    /** 草稿/预览编号 */
    private String previewNo;

    /** 本版对应的资源占用编号 */
    private String holdNo;

    /** 本版完整内容快照：项目、人员、资源 */
    private String snapshot;

    /** 门店编号 */
    private String storeNo;

    /** 版本状态：DRAFT 草稿、APPLYING 在途（资源命令已发）、CONFIRMED 已生效、REJECTED 资源拒绝、RELEASING 待释放、SUPERSEDED 已被新版取代、EXPIRED 草稿过期、DISCARDED 已放弃 */
    private String status;

    /** 本版的开始时间 */
    private LocalDateTime startAt;

    /** 本版的结束时间 */
    private LocalDateTime endAt;

    /** 业务时区 */
    private String timezone;

    /** 本版人数 */
    private Integer partySize;

    /** 顾客引用 */
    private String customerRef;

    /** 临客资料引用 */
    private String guestRef;

    /** 适用的预约规则版本 */
    private String policyVersionNo;

    /** 发起本次修订的人员编号 */
    private String actorNo;

    /** 发起方：CONSUMER 顾客、MERCHANT 商家员工、SYSTEM 系统 */
    private String actorRealm;

    /** 草稿过期时间 */
    private LocalDateTime expiresAt;

    /** 变更号：这次变更对外的编号（出参的 operationNo）；草稿在受理时取号，取消、爽约的修订也有 */
    private String changeNo;

    /** 草稿基于的预约单版本（ord_appointment.version，新约为 0）；转在途与许可时核对预约单仍是这一版 */
    private Long basedOnRevision;

    /** 发起人类型（同一发起方下的细分，如店主、员工、顾客本人） */
    private String actorKind;

    /** 这次变更做什么：CREATE 新约、CHANGE 改约、RECEPTION_CHANGE 到店后改、CANCEL 取消、NO_SHOW 爽约 */
    private String action;

    /** 冻结的资源计划（原样作资源命令载荷）；取消、爽约的修订沿用当前那一版的计划 */
    private String frozenPlan;

    /** 资源计划摘要，核对回执用 */
    private String planHash;

    /** 资源拒绝或释放的原因码 */
    private String rejectCode;

    /** 在途或待释放时下次重试时刻；后台按它扫描，用行锁抢占 */
    private LocalDateTime nextRetryAt;

    /** 同一预约只有一个变更在途的闸门：在途或待释放时等于预约单号，否则为空（生成列，只读） */
    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private String applyingKey;
}
