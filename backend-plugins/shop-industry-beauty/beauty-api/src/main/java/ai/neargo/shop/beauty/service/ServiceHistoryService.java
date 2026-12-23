package ai.neargo.shop.beauty.service;

import ai.neargo.shop.beauty.dto.ServiceHistoryVO;
import ai.neargo.shop.common.PageData;

/** 服务历史（TDD-美业当日概览与服务历史）：按开单时间从新到旧，不含作废的服务单。必须在事务外调用。 */
public interface ServiceHistoryService {
    /** 一位会员在本店的；要有看顾客的权限，金额另要看订单的权限。 */
    PageData<ServiceHistoryVO> ofMember(String entityNo, String storeNo, String actorNo, String memberNo, int page,
            int size);

    /** 顾客本人在各家店的；不给技师编号。 */
    PageData<ServiceHistoryVO> mine(String userNo, int page, int size);
}
