package ai.neargo.shop.beauty.dto;

import java.time.Instant;

/**
 * 一笔受影响的预约：由现有状态查出来，改期、换人、取消或做完后自己消失。
 *
 * @param workOrderNo 已开单才有
 * @param personnelNo 受影响的那一项约的技师；只占房间的没有
 * @param cause       为什么受影响，只在查「还没处理的」时给；同时有几个原因时取排在后面的
 */
public record AffectedAppointmentVO(String appointmentNo, String workOrderNo, String status, Instant startAt,
        Instant endAt, String personnelNo, String cause) {
    /** 前一位还没做完，已经压到这一笔；做完或挪开就不列了。 */
    public static final String OVERRUN = "OVERRUN";
    /** 技师请假。 */
    public static final String STAFF_LEAVE = "STAFF_LEAVE";
    /** 门店停约。 */
    public static final String STORE_CLOSED = "STORE_CLOSED";
    /** 技师已停用，或到那时已不在本店任职。 */
    public static final String STAFF_LEFT = "STAFF_LEFT";
}
