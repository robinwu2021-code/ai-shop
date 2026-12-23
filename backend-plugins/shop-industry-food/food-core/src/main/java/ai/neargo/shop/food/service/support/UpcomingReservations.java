package ai.neargo.shop.food.service.support;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.StoreSeatingOptions;
import ai.neargo.shop.food.entity.FnbTable;
import ai.neargo.shop.food.mapper.ReservationTableMapper;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import tools.jackson.databind.ObjectMapper;

/** 桌子后面有预约时，现在还能不能让人坐。开台、换桌、拼桌、先付下单都问这里。 */
public final class UpcomingReservations {
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm");
    private final ReservationTableMapper reservations;
    private final ObjectMapper json;

    public UpcomingReservations(ReservationTableMapper reservations, ObjectMapper json) {
        this.reservations = reservations;
        this.json = json;
    }

    /**
     * 没有预约的客人，离下一笔预约不到门店设的时长（{@link StoreSeatingOptions#RESERVATION_HOLD_MINUTES}）就不能坐，
     * 正好那么久可以。有预约挡着就拒绝，并说出是哪张桌、几点。预约的客人到店时带上自己那笔的结束时间 {@code reservedUntil}，
     * 只看到那时为止：紧接着的下一笔预约不挡他；没有预约的客人传空。
     */
    public void requireFree(String entity, FnbTable table, Instant at, Instant reservedUntil) {
        var store = reservations.store(entity, table.getStoreNo());
        var until = reservedUntil == null ? at.plus(Duration.ofMinutes(holdMinutes(store))) : reservedUntil;
        var next = reservations.nearest(entity, table.getStoreNo(), table.getTableNo(), utc(at), utc(until));
        if (next == null) {
            return;
        }
        String name = table.getName() == null || table.getName().isBlank() ? table.getCode() : table.getName();
        throw BizException.of(ErrorCode.FOOD_TABLE_RESERVED, name,
                next.atOffset(ZoneOffset.UTC).atZoneSameInstant(store == null ? ZoneOffset.UTC : ZoneId.of(store.timezone()))
                        .format(CLOCK));
    }

    private int holdMinutes(ReservationTableMapper.StoreRow store) {
        var names = new ArrayList<String>();
        if (store != null) json.readTree(store.capabilities()).forEach(item -> names.add(item.asString()));
        return StoreSeatingOptions.reservationHoldMinutes(names);
    }

    private static LocalDateTime utc(Instant at) {
        return LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }
}
