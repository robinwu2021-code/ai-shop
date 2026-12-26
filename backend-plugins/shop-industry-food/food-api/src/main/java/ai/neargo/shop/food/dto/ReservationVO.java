package ai.neargo.shop.food.dto;

import java.time.Instant;

/**
 * No buyer credentials, and a deposit reference does not assert payment success.
 *
 * @param contactRef   预订人姓名；只有列表与详情回，写接口的回应为空（那些只要核销权限，回应还会存进防重记录）
 * @param contactPhone 预订人电话，没留为空；同上
 * @param note         预订备注，没有为空；同上
 * @param noShowFrom   从这一刻起可以标「未到」
 */
public record ReservationVO(String reservationNo,int partySize,Instant startAt,Instant endAt,String status,
        String depositRef,String checkNo,long version,String contactRef,String contactPhone,Instant noShowFrom,
        String note) { }
