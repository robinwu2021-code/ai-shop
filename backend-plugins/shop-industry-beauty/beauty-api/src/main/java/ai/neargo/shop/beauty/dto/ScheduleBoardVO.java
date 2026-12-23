package ai.neargo.shop.beauty.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * 门店一天的排程（TDD-美业全店排程与超时）。各段都裁到当天；{@code zoneId} 是门店当地时区，{@code date} 按它算。
 *
 * @param now 算这份排程的时刻，超时与空闲都以它为准
 */
public record ScheduleBoardVO(LocalDate date, String zoneId, Instant now, List<Resource> resources) {
    /** 技师请假。 */
    public static final String LEAVE = "LEAVE";
    /** 门店停约。 */
    public static final String CLOSED = "CLOSED";
    /** 已约，还没开工。 */
    public static final String BOOKED = "BOOKED";
    /** 正在做，含暂停。 */
    public static final String IN_USE = "IN_USE";
    /** 已做完，用实际起止。 */
    public static final String DONE = "DONE";

    /**
     * 一位技师、一间房、一个座位或一台设备。
     *
     * @param personnelNo 只有技师有
     * @param active 停用的、那天不在本店任职的为 false；它们只在当天还有占用时才列
     * @param shifts 班次，原样班表，没扣请假与停约
     * @param idle 从此刻起能接新安排的各段；过去的日子没有
     */
    public record Resource(String resourceNo, String resourceType, String name, String personnelNo, boolean active,
            int capacity, List<Span> shifts, List<Off> offs, List<Occupancy> occupancies, List<Span> idle) {}

    public record Span(Instant startAt, Instant endAt) {}

    /** 不接新安排的一段；原因不给，看停约列表要店铺管理权限。 */
    public record Off(String type, Instant startAt, Instant endAt) {}

    /**
     * 一项服务占着的一段。
     *
     * @param endAt 正在做的取预计结束与此刻中较晚的
     * @param overrun 正在做，并且已经过了预计结束
     */
    public record Occupancy(String appointmentNo, String workOrderNo, String skuNo, String state, Instant startAt,
            Instant endAt, boolean overrun) {}
}
