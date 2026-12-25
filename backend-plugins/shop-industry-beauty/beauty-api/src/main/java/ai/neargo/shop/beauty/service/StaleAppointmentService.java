package ai.neargo.shop.beauty.service;

import ai.neargo.shop.beauty.dto.StaleAppointmentVO;
import ai.neargo.shop.common.PageData;

/** 隔天没收尾的预约（TDD-美业隔天没收尾的单），只读。必须在事务外调用。 */
public interface StaleAppointmentService {
    /** 门店当地今天零点之前开始、计划已经结束、还没了结的，新的在前；要有查看预约权限。 */
    PageData<StaleAppointmentVO> list(String entityNo, String storeNo, String actorNo, int page, int size);
}
