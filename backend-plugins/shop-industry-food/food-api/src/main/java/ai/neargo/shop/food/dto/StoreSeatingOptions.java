package ai.neargo.shop.food.dto;

import java.util.List;
import java.util.Set;

/**
 * 门店设定里和入桌有关、归商家自己改的几项，存在门店设定的能力清单（{@code capabilities}）里：写了才算开。
 *
 * <p>不写就是原来的行为：顾客扫码后等店员确认入桌，桌上没有预点单时只能找店员开台。
 */
public final class StoreSeatingOptions {
    /** 桌上有开着的预点单时，顾客扫码直接加入，不用店员确认。 */
    public static final String GUEST_AUTO_JOIN = "GUEST_AUTO_JOIN";
    /** 桌上没有预点单时，允许第一位扫码的顾客自己开台（只对先吃后付有意义）。 */
    public static final String GUEST_OPEN_CHECK = "GUEST_OPEN_CHECK";
    public static final Set<String> ALL = Set.of(GUEST_AUTO_JOIN, GUEST_OPEN_CHECK);

    /**
     * 有预约的桌，离预约还有多久就不再给没预约的客人坐：写 {@code RESERVATION_HOLD_MINUTES:90}，0 到 1440 分钟；
     * 0 是到了预约时间才拦。不写或写错按 {@link #DEFAULT_RESERVATION_HOLD_MINUTES}。
     */
    public static final String RESERVATION_HOLD_MINUTES = "RESERVATION_HOLD_MINUTES:";
    public static final int DEFAULT_RESERVATION_HOLD_MINUTES = 120;

    /** 这一项归商家管。 */
    public static boolean owns(String capability) {
        return ALL.contains(capability) || holds(capability);
    }

    public static boolean holds(String capability) {
        return capability.startsWith(RESERVATION_HOLD_MINUTES);
    }

    /** 时长写得对：最多写一次，而且在范围里。 */
    public static boolean validHold(List<String> capabilities) {
        var written = capabilities.stream().filter(StoreSeatingOptions::holds).toList();
        return written.isEmpty() || written.size() == 1 && minutes(written.getFirst()) >= 0;
    }

    /** 从门店能力清单读预约前留桌的时长（分钟）。 */
    public static int reservationHoldMinutes(List<String> capabilities) {
        return capabilities.stream().filter(StoreSeatingOptions::holds).mapToInt(StoreSeatingOptions::minutes)
                .filter(minutes -> minutes >= 0).findFirst().orElse(DEFAULT_RESERVATION_HOLD_MINUTES);
    }

    /** 写错回 -1 */
    private static int minutes(String capability) {
        String value = capability.substring(RESERVATION_HOLD_MINUTES.length());
        if (!value.matches("[0-9]{1,4}")) return -1;
        int minutes = Integer.parseInt(value);
        return minutes <= 1440 ? minutes : -1;
    }

    private StoreSeatingOptions() {
    }
}
