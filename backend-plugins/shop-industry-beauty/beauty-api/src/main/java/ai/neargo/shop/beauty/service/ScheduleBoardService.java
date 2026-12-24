package ai.neargo.shop.beauty.service;

import ai.neargo.shop.beauty.dto.ScheduleBoardVO;

import java.time.LocalDate;

/** 全店排程（TDD-美业全店排程与超时）：每位技师、每间房一天里的班次、请假、停约、占用与空闲，每次现算。必须在事务外调用。 */
public interface ScheduleBoardService {
    /** {@code date} 为空就是门店当地的今天，前后各 31 天，超出 400；要有查看预约权限。 */
    ScheduleBoardVO board(String entityNo, String storeNo, String actorNo, LocalDate date);

    /** 技师本人的一天，日期同上；只有他自己那一行，这天没有安排就没有。账号没关联技师、没有看自己任务的权限 403。 */
    ScheduleBoardVO mine(String entityNo, String storeNo, String actorNo, LocalDate date);
}
