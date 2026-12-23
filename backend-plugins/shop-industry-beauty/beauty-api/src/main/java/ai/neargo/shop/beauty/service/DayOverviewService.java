package ai.neargo.shop.beauty.service;

import ai.neargo.shop.beauty.dto.DayOverviewVO;

import java.time.LocalDate;

/** 当日概览（TDD-美业当日概览与服务历史）：预约与来客的人数，每次现算。必须在事务外调用。 */
public interface DayOverviewService {
    /** {@code date} 为空就是门店当地的今天，前后各 31 天，超出 400；要有查看预约权限。 */
    DayOverviewVO get(String entityNo, String storeNo, String actorNo, LocalDate date);
}
