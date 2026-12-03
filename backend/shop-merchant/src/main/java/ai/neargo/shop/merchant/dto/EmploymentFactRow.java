package ai.neargo.shop.merchant.dto;

import java.time.LocalDateTime;

/** 未删人员的一条未删任职；状态原样带出，由调用方筛。 */
public record EmploymentFactRow(String personnelNo, String personnelStatus, String assignmentNo, String storeNo,
        String status, boolean publicVisible, LocalDateTime validFrom, LocalDateTime validTo) {
}
