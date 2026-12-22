package ai.neargo.shop.beauty.service;

import ai.neargo.shop.beauty.dto.CreateStoreResourceReq;
import ai.neargo.shop.beauty.dto.PersonnelSkillsVO;
import ai.neargo.shop.beauty.dto.StoreResourceVO;
import ai.neargo.shop.beauty.dto.UpdatePersonnelSkillsReq;
import ai.neargo.shop.beauty.dto.UpdateStoreResourceReq;
import ai.neargo.shop.beauty.dto.UpdateWeeklyScheduleReq;
import ai.neargo.shop.beauty.dto.WeeklyScheduleVO;

import java.util.List;

/**
 * 门店维护预约用的资源：房间（座位、设备）、每周班表、技师技能（TDD-美业加项撤单与排班维护）。权限由入口按店铺管理判。
 * 会让未完成的预约开不了工的改动一律拒绝（10409 {@code BOOKINGS_AFFECTED}）。必须在事务外调用。
 */
public interface StoreResourceService {
    /** 本店的房间、座位、设备，含停用的，按名称排。技师不在这里：他们的资源随班表或技能自动建。 */
    List<StoreResourceVO> resources(String entityNo, String storeNo);

    /** 新建并默认全天可约（没有班表的房间约不到）；同键重放返回原来那个。 */
    StoreResourceVO createResource(String entityNo, String storeNo, String actorNo, CreateStoreResourceReq request,
            String idempotencyKey);

    StoreResourceVO updateResource(String entityNo, String storeNo, UpdateStoreResourceReq request);

    /** 一位技师或一个房间在本店的每周班表；{@code personnelNo} 与 {@code resourceNo} 只给一个。 */
    WeeklyScheduleVO schedule(String entityNo, String storeNo, String personnelNo, String resourceNo);

    /** 整组覆盖本店的每周班表；空组 = 不可约。 */
    WeeklyScheduleVO updateSchedule(String entityNo, String storeNo, UpdateWeeklyScheduleReq request);

    PersonnelSkillsVO skills(String entityNo, String storeNo, String personnelNo);

    /** 整组覆盖这位技师会做的项目；新加的只对本店，撤掉主体级的对全主体生效。 */
    PersonnelSkillsVO updateSkills(String entityNo, String storeNo, String actorNo, UpdatePersonnelSkillsReq request);
}
