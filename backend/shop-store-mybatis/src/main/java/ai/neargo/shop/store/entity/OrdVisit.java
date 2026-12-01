package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDate;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 到店单：一次到店消费的容器，从开始到结清；下面可以有多张商家订单。并台、拆台记在它自己身上：并入了哪张、从哪张拆出
 *
 * <p>表 {@code ord_visit}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("ord_visit")
public class OrdVisit extends BaseEntity {

    /** 商家主体编号（业务发生时的主体快照，不等于账号或支付商户号） */
    private String entityNo;

    /** 到店单号 */
    private String checkNo;

    /** 门店编号 */
    private String storeNo;

    /** 开单营业日 */
    private LocalDate businessDate;

    /** 开单时适用的规则版本编号 */
    private String policyNo;

    /** 人数 */
    private Integer partySize;

    /** 付款方式：PREPAY 先付后享、POSTPAY 先享后付 */
    private String payMode;

    /** 状态：OPEN 消费中、FROZEN 已冻结（结账核对中不许加单）、SETTLING 结账中、CLOSED 已结清、MERGED 已并入他单、VOIDED 已作废 */
    private String status;

    /** 开单时间（开台/开工单） */
    private LocalDateTime openedAt;

    /** 关闭时间 */
    private LocalDateTime closedAt;

    /** 当前负责服务的员工编号 */
    private String serviceEmployeeNo;

    /** 场地状态：OPEN 使用中、TO_CLEAN 待清台、RELEASED 已释放，与结清状态分开 */
    private String serviceState;

    /** 到店单类型：DINE 普通堂食、BUFFET 自助餐、GROUP_MEAL 团餐、SERVICE 美业服务工单 */
    private String visitKind;

    /** 所在桌台或服务房间编号（资源定义在平台基础库） */
    private String resourceNo;

    /** 来源预约单号 */
    private String appointmentNo;

    /** 来源排队号 */
    private String queueTicketNo;

    /** 已识别顾客的引用（会员编号等） */
    private String customerRef;

    /** 顾客身份类型：MEMBER 会员、GUEST 临客、ANONYMOUS 匿名 */
    private String identityKind;

    /** 联系人信息的加密存储引用（团餐联系人等） */
    private String contactRef;

    /** 团餐所属单位编号 */
    private String organizationNo;

    /** 自助餐/团餐所用餐单编号 */
    private String menuNo;

    /** 餐单版本号 */
    private String menuRevisionNo;

    /** 团餐保底人数 */
    private Integer guaranteedPersons;

    /** 实际到场人数 */
    private Integer actualPersons;

    /** 自助餐每人可入场次数上限 */
    private Integer maxEntriesPerPerson;

    /** 计划开始时间（自助餐场次、团餐用餐时段） */
    private LocalDateTime startsAt;

    /** 计划结束时间 */
    private LocalDateTime endsAt;

    /** 实际开始服务时间 */
    private LocalDateTime startedAt;

    /** 服务范围完工时间 */
    private LocalDateTime finishedAt;

    /** 服务范围是否已冻结（结账检查后不能再加项目）：1 是、0 否 */
    private Integer scopeFrozen;

    /** 服务范围版本号，每次加减项目递增 */
    private Long scopeRevision;

    /** 冻结原因 */
    private String freezeReason;

    /** 并台：本单并入了哪张到店单 */
    private String mergedIntoCheckNo;

    /** 拆台：本单是从哪张到店单拆出来的 */
    private String splitFromCheckNo;

    /** 作废原因 */
    private String cancelReason;
}
