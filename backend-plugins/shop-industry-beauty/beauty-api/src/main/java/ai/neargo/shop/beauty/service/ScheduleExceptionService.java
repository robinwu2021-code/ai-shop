package ai.neargo.shop.beauty.service;

import ai.neargo.shop.beauty.dto.AffectedAppointmentQuery;
import ai.neargo.shop.beauty.dto.AffectedAppointmentVO;
import ai.neargo.shop.beauty.dto.CreateScheduleExceptionReq;
import ai.neargo.shop.beauty.dto.ScheduleExceptionVO;

import java.util.List;

/**
 * 请假、停约与受影响的预约（TDD-美业请假与停用技师）。请假与停约只挡新的安排：已约的不取消，客人来了照样能开工。都只管本店。
 * 前三个的权限由入口按店铺管理判。必须在事务外调用。
 */
public interface ScheduleExceptionService {
    /** 本店还没结束的请假与停约，按开始日期排。 */
    List<ScheduleExceptionVO> list(String entityNo, String storeNo);

    /** 同键重放返回原来那条；首日早于门店当地今天 400，技师不在本店 404，他在本店没有班表 10409 {@code NO_SCHEDULE}。 */
    ScheduleExceptionVO create(String entityNo, String storeNo, String actorNo, CreateScheduleExceptionReq request,
            String idempotencyKey);

    /** 撤销后立即可约；已撤销的再撤直接成功。 */
    void cancel(String entityNo, String storeNo, String exceptionNo);

    /** 受影响的预约，按开始时间排，最多 100 条；要有查看预约权限。 */
    List<AffectedAppointmentVO> affected(String entityNo, String storeNo, String actorNo,
            AffectedAppointmentQuery query);
}
