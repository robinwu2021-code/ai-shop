package ai.neargo.shop.spi.notify;

import ai.neargo.shop.event.DomainEvent;

import java.util.List;

/**
 * 行业业务交给通知域发的一条通知（TDD-美业通知提醒与单据打印 §2）：业务定场景、收件人与文案，通道开关、去重、投递都归通知域。
 * 用 {@code EventPublisher.publish(通知号, 本事件)} 发布，通知号由业务事实推出：同一件事重复发布，每个收件人只收一次。
 *
 * <p>一条通知发给顾客，或发给店员（{@code personnelNos} 点名的人与 {@code staffRoles} 的角色取并集），按场景只用其中一种。
 *
 * @param scene          场景码，也是事件类型；取本类常量
 * @param customerUserNo 收信的顾客号；发给店员时为空
 * @param personnelNos   点名的人员号，由商家域换成登录账号
 * @param staffRoles     {@code MerchantStaffPort} 的角色码；店主始终在内。为空表示不按角色发
 * @param bizType        业务对象类型，与 {@code bizNo} 一起记在站内信上
 */
public record BusinessNotice(String scene, String entityNo, String storeNo, String customerUserNo,
        List<String> personnelNos, List<String> staffRoles, String title, String body, String bizType,
        String bizNo) implements DomainEvent {
    /** 服务预约约好、改约、取消与到店提醒（顾客）。 */
    public static final String SERVICE_APPOINTMENT = "SERVICE_APPOINTMENT_NOTICE";
    /** 服务收款、退款结果（顾客）。 */
    public static final String SERVICE_PAYMENT = "SERVICE_PAYMENT_NOTICE";
    /** 派工、改时间、换人、超时（做这项服务的人）。 */
    public static final String SERVICE_TASK = "SERVICE_TASK_NOTICE";
    /** 顾客自己约或改、超时压到下一位、请假影响到预约（前台与店长）。 */
    public static final String SERVICE_SCHEDULE = "SERVICE_SCHEDULE_NOTICE";
    /** 收了款没用上、退了款没收尾（店长）。 */
    public static final String SERVICE_TRADE_EXCEPTION = "SERVICE_TRADE_EXCEPTION";

    public BusinessNotice {
        personnelNos = personnelNos == null ? List.of() : List.copyOf(personnelNos);
        staffRoles = staffRoles == null ? List.of() : List.copyOf(staffRoles);
    }

    @Override
    public String aggregateType() {
        return bizType;
    }

    @Override
    public String aggregateId() {
        return bizNo;
    }

    @Override
    public String eventType() {
        return scene;
    }
}
