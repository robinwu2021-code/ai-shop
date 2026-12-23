package ai.neargo.shop.beauty.dto;

import java.time.OffsetDateTime;

/**
 * 一位技师实际做这一项的一段时间：暂停、换人都另起一段。谁做的、做了多久、是不是顾客指定，业绩归属照这个算。
 *
 * @param designated 顾客指定的就是这位
 */
public record WorkOrderParticipationVO(String participationNo, String personnelNo, String roleCode,
        OffsetDateTime startedAt, OffsetDateTime endedAt, boolean designated) { }
