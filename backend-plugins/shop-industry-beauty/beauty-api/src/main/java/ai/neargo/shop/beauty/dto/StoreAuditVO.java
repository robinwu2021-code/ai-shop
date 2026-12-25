package ai.neargo.shop.beauty.dto;

import java.time.Instant;

/**
 * 店里的一次关键动作（TDD-店内操作记录查询）。不带金额，也不带登录号、顾客编号；要看金额按单号进详情。
 *
 * @param action 动作码，如 {@code BEAUTY_TASK_ASSIGN}
 * @param detail 做了什么和原因，直接显示
 * @param critical 是不是高危动作（撤单、批退款等）
 * @param operatorName 谁做的；查不到姓名时为空
 * @param refNo 记在哪个号上：有服务单的是服务单号，还没有的是预约号，认领散客的是散客号
 * @param fromPersonnelNo 换技师时原来的技师
 * @param toPersonnelNo 换技师时接手的技师
 * @param fromPersonnelName 原来那位的称呼；已不在本店任职或暂时查不到时为空
 * @param toPersonnelName 接手那位的称呼；为空的情形同上
 */
public record StoreAuditVO(String action, String detail, boolean critical, String operatorName, String refNo,
        String workOrderNo, String appointmentNo, String aftersaleNo, String fromPersonnelNo, String toPersonnelNo,
        String fromPersonnelName, String toPersonnelName, Instant at) {
}
