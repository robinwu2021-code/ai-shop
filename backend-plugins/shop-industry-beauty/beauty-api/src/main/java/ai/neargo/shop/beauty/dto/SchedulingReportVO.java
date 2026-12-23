package ai.neargo.shop.beauty.dto;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 服务业报表首期（BAPI-119 子集，TDD-服务业报表）：预约按开始时间落在窗口内计数，不含金额。
 *
 * @param appointments  预约数：除占位（HELD）以外的全部预约
 * @param arrivals      到店数：ARRIVED
 * @param arrivalRateBp 到店率（万分比）= 到店 ÷（预约 − 取消）；分母为 0 时为 null
 * @param byPersonnel   窗口内做完的项目，按实际做的人算（按做完的时刻落在窗口内，不看预约时间），按项数降序、人员号升序
 * @param topServices   到店预约的项目按规格计数，前 5，按次数降序、规格号升序
 */
public record SchedulingReportVO(OffsetDateTime from, OffsetDateTime to, long appointments, long arrivals,
        Integer arrivalRateBp, long noShows, long cancellations, List<PersonnelCount> byPersonnel,
        List<ServiceCount> topServices) {
    public SchedulingReportVO {
        byPersonnel = List.copyOf(byPersonnel);
        topServices = List.copyOf(topServices);
    }

    /**
     * @param services   做了几项；一项里换过人的，每个人都算一项
     * @param designated 其中顾客指定他做的
     * @param seconds    实际做的时间，不含暂停
     */
    public record PersonnelCount(String personnelNo, long services, long designated, long seconds) { }

    public record ServiceCount(String skuNo, long services) { }
}
