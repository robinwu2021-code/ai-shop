package ai.neargo.shop.beauty.dto;

/**
 * 隔天没收尾的一笔预约（TDD-美业隔天没收尾的单）：由现有状态查出来，了结了自己消失。
 *
 * @param kind 停在哪一步，一笔只有一种
 */
public record StaleAppointmentVO(String kind, AppointmentSummaryVO appointment) {
    /** 没签到。 */
    public static final String NOT_ARRIVED = "NOT_ARRIVED";
    /** 签到了，没开服务单。 */
    public static final String NOT_OPENED = "NOT_OPENED";
    /** 开了服务单，没做完；付没付看 {@link AppointmentSummaryVO#paymentState()}。 */
    public static final String NOT_FINISHED = "NOT_FINISHED";
    /** 做完了，没关单。 */
    public static final String NOT_CLOSED = "NOT_CLOSED";
}
