package ai.neargo.shop.beauty.entity;

import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** 预约单；保存本域事实，公共人员/资源/资金仅保存引用。 */
@Getter
@Setter
@TableName("bty_appointment")
public class BtyAppointment extends BaseEntity {
    /** 预约单状态（定稿注释的取值）：新写的 SQL 与代码引用本常量。 */
    public static final String HELD = "HELD";
    public static final String CONFIRMED = "CONFIRMED";
    public static final String ARRIVED = "ARRIVED";
    /** 工单进入服务（第一个任务开工）。 */
    public static final String IN_SERVICE = "IN_SERVICE";
    /** 工单关单。 */
    public static final String COMPLETED = "COMPLETED";
    /** 取消（含门店订单全额退款后、工单没有剩余任务时的取消）。 */
    public static final String CANCELLED = "CANCELLED";
    /** 爽约。 */
    public static final String NO_SHOW = "NO_SHOW";
    /** 预约来源：ONLINE 顾客自己约，STAFF 员工代约，WALK_IN 现场开单（人就在店里，不发预约通知）。 */
    public static final String ONLINE = "ONLINE";
    public static final String STAFF = "STAFF";
    public static final String WALK_IN = "WALK_IN";
    /** 存在行业库 {@code bty_appointment}（TDD-美业预约收口行业库 §2.1，原交易库 ord_appointment），只存美业预约；餐饮订位在 {@code fnb_reservation}。表的 {@code tenant_no} 没有库默认值，平台审计也不填它：在这里带上。 */
    public BtyAppointment() {
        setTenantNo(BeautyTenant.NO);
    }
    /** 人数：美业一个预约服务一位顾客（交易库设计的人数列，默认 0 会让人数统计失真；美业-预约功能 Y4）。 */
    private Integer partySize = 1;
    /** 可信经营主体数据域。 */
    private String entityNo;
    /** 预约号。 */
    private String appointmentNo;
    /** 门店。 */
    private String storeNo;
    /** 已识别客户引用。 */
    private String customerRef;
    /** 受控临客资料引用。 */
    private String guestRef;
    /** ONLINE或PHONE或WALK_IN或STAFF。 */
    private String source;
    /** 预约状态。 */
    private String status;
    /** 服务开始。 */
    private LocalDateTime startAt;
    /** 服务结束。 */
    private LocalDateTime endAt;
    /** 业务时区。 */
    private String timezone;
    /** 资源凭证。 */
    private String holdNo;
    /** 受理规则。 */
    private String policyVersionNo;
    /** 签到。 */
    private LocalDateTime checkedInAt;
    /** 已开的工单（V9.1）：预约侧的护栏看这一列，不联查行业库的工单表。 */
    private String workOrderNo;
    /** 取消或爽约的原因（最长 500）：受理取消、爽约时写，释放资源被拒时清掉（TDD §2.6 第 12 项，原来只在操作日志里）。 */
    private String cancelReason;
    /** 取消或爽约的凭证引用（登记爽约时的证明材料）；没有为空。 */
    private String cancelEvidenceRef;
    /** 当前生效的预约修订号（bty_appointment_revision.arrangement_revision）；还没有生效版为 0（§2.6 第 4–6 项 4-4b-2，取代当前行）。 */
    private Long currentRevision;
}
