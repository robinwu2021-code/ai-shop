package ai.neargo.shop.food.dto;

import java.time.Instant;

/**
 * Dining reception contract; monetary authority remains outside this resource.
 *
 * @param startedAt 这桌客人坐下的时间，换桌、加桌后照旧；某张桌自己的起讫看占用历史 {@link TableOccupancyVO}
 */
public record OccupancyVO(String occupancyNo, String tableNo, String checkNo, int seats, Instant startedAt) {}
