package ai.neargo.shop.food.service.support;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.entity.FnbTable;
import ai.neargo.shop.food.mapper.ReservationTableMapper;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/** 桌子后面有预约时，现在还能不能让人坐。开台、换桌、拼桌、先付下单都问这里，时长只写这一处。 */
public final class UpcomingReservations {
    /** 没有预约的客人：离下一笔预约不到这么久就不能坐，正好这么久可以。 */
    public static final Duration WALK_IN_CLEARANCE = Duration.ofHours(2);

    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm");
    private final ReservationTableMapper reservations;

    public UpcomingReservations(ReservationTableMapper reservations) {
        this.reservations = reservations;
    }

    /**
     * 有预约挡着就拒绝，并说出是哪张桌、几点。预约的客人到店时带上自己那笔的结束时间 {@code reservedUntil}，
     * 只看到那时为止：紧接着的下一笔预约不挡他；没有预约的客人传空。
     */
    public void requireFree(String entity, FnbTable table, Instant at, Instant reservedUntil) {
        var until = reservedUntil == null ? at.plus(WALK_IN_CLEARANCE) : reservedUntil;
        var next = reservations.nearest(entity, table.getStoreNo(), table.getTableNo(), utc(at), utc(until));
        if (next == null) {
            return;
        }
        String zone = reservations.storeTimezone(entity, table.getStoreNo());
        String name = table.getName() == null || table.getName().isBlank() ? table.getCode() : table.getName();
        throw BizException.of(ErrorCode.FOOD_TABLE_RESERVED, name,
                next.atOffset(ZoneOffset.UTC).atZoneSameInstant(zone == null ? ZoneOffset.UTC : ZoneId.of(zone))
                        .format(CLOCK));
    }

    private static LocalDateTime utc(Instant at) {
        return LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }
}
