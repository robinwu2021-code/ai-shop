package ai.neargo.shop.food.dto;

import java.util.Set;

/**
 * 门店设定里和入桌有关的两项，存在门店设定的能力清单（{@code capabilities}）里：写了才算开。
 *
 * <p>不写就是原来的行为：顾客扫码后等店员确认入桌，桌上没有预点单时只能找店员开台。
 */
public final class StoreSeatingOptions {
    /** 桌上有开着的预点单时，顾客扫码直接加入，不用店员确认。 */
    public static final String GUEST_AUTO_JOIN = "GUEST_AUTO_JOIN";
    /** 桌上没有预点单时，允许第一位扫码的顾客自己开台（只对先吃后付有意义）。 */
    public static final String GUEST_OPEN_CHECK = "GUEST_OPEN_CHECK";
    public static final Set<String> ALL = Set.of(GUEST_AUTO_JOIN, GUEST_OPEN_CHECK);

    private StoreSeatingOptions() {
    }
}
