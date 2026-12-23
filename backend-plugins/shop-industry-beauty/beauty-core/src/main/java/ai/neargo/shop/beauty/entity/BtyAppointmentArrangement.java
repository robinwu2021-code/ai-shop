package ai.neargo.shop.beauty.entity;

import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** Durable source-owned appointment arrangement; not external resource authority. */
@Getter
@Setter
@TableName("bty_appointment_revision")
public class BtyAppointmentArrangement extends BaseEntity {
    /** 存在行业库 {@code bty_appointment_revision}（TDD-美业预约收口行业库 §2.1）。共用表的 {@code tenant_no} 没有库默认值，平台审计也不填它：在这里带上。 */
    public BtyAppointmentArrangement() {
        setTenantNo(BeautyTenant.NO);
    }
    /**
     * 修订状态（TDD-美业预约收口行业库 §2.1；短值，不超过 10 个字符）：只在这里写字面量，别处引用本常量。
     * 草稿 → 生效 / 资源拒绝（与资源占用同一事务）；草稿另有过期、放弃，生效的旧版被新版取代。
     */
    public static final String DRAFT = "DRAFT";
    public static final String CONFIRMED = "CONFIRMED";
    public static final String REJECTED = "REJECTED";
    public static final String SUPERSEDED = "SUPERSEDED";
    public static final String EXPIRED = "EXPIRED";
    public static final String DISCARDED = "DISCARDED";

    /** 到店之后的两种变更（{@code action}）：加项、没开工的项目换技师；其余动作见字段说明。 */
    public static final String ADD_ITEM = "ADD_ITEM";
    public static final String CHANGE_STAFF = "CHANGE_STAFF";

    private String entityNo;
    private String appointmentNo;
    private Long arrangementRevision;
    private String previewNo;
    private String holdNo;
    private String snapshot;
    private String storeNo;
    private String status;
    private LocalDateTime startAt;
    private LocalDateTime endAt;
    private String timezone;
    private String customerRef;
    private String guestRef;
    private String policyVersionNo;
    private String actorNo;
    private String actorRealm;
    private String actorKind;
    private LocalDateTime expiresAt;
    /** 草稿基于的预约单版本（{@code bty_appointment.version}），新约为 0。 */
    private Long basedOnRevision;
    /** 这次变更做什么：CREATE、CHANGE、RECEPTION_CHANGE、CANCEL、NO_SHOW，以及 {@link #ADD_ITEM}、{@link #CHANGE_STAFF}。 */
    private String action;
    /** 本版人数：美业固定 1（美业-预约功能 Y4）。 */
    private Integer partySize = 1;
    private String frozenPlan;
    private String planHash;
    /** 变更号：这次变更对外的编号（出参的 operationNo）。 */
    private String changeNo;
    private String rejectCode;
    /** 请求键摘要：同一门店同一动作同一键只受理一次（唯一键防重，§2.3）。 */
    private String requestKeyHash;
    /** 规范化请求体摘要：同键重放时比对，不同即冲突。 */
    private String requestHash;
}
