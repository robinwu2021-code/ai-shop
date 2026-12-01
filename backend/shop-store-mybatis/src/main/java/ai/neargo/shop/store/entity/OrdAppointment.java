package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 预约单：时间、顾客、人数、订金、状态；资源占用走平台基础的预约
 *
 * <p>表 {@code ord_appointment}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("ord_appointment")
public class OrdAppointment extends BaseEntity {

    /** 商家主体编号（业务发生时的主体快照，不等于账号或支付商户号） */
    private String entityNo;

    /** 预约单号 */
    private String appointmentNo;

    /** 门店编号 */
    private String storeNo;

    /** 已识别顾客的引用（会员编号等） */
    private String customerRef;

    /** 临客资料引用 */
    private String guestRef;

    /** 预约来源：ONLINE 线上、PHONE 电话、WALK_IN 到店登记、STAFF 员工代约 */
    private String source;

    /** 状态：HELD 占位待确认、CONFIRMED 已确认、ARRIVED 已到店、IN_SERVICE 服务中、COMPLETED 已完成、CANCELLED 已取消、NO_SHOW 爽约 */
    private String status;

    /** 预约开始时间 */
    private LocalDateTime startAt;

    /** 预约结束时间 */
    private LocalDateTime endAt;

    /** 业务时区 */
    private String timezone;

    /** 资源占用编号（平台基础库的预约占位） */
    private String holdNo;

    /** 受理时适用的预约规则版本 */
    private String policyVersionNo;

    /** 签到时间 */
    private LocalDateTime checkedInAt;

    /** 预约类型：TABLE 餐饮订位、SERVICE 美业服务预约 */
    private String appointmentKind;

    /** 人数 */
    private Integer partySize;

    /** 联系方式的加密存储引用 */
    private String contactRef;

    /** 当前生效的预约修订版本号（对应 ord_appointment_revision） */
    private Long currentRevision;

    /** 应收订金（分）；0 表示无需订金，实收见挂在本预约单上的收款记录 */
    private Long depositMinor;

    /** 订金币种 */
    private String currency;

    /** 订金状态：NONE 无、UNPAID 待付、PAID 已付、APPLIED 已抵扣、REFUNDED 已退、FORFEITED 已没收 */
    private String depositStatus;

    /** 到店后转成的到店单号 */
    private String checkNo;

    /** 顾客备注 */
    private String remark;

    /** 取消或爽约原因 */
    private String cancelReason;

    /** 已开的服务工单（行业库）；预约侧的护栏看这一列 */
    private String workOrderNo;

    /** 取消或爽约的凭证引用（如登记爽约时的证明材料）；没有为空 */
    private String cancelEvidenceRef;
}
