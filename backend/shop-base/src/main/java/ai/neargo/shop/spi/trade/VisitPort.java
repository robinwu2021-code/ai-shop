package ai.neargo.shop.spi.trade;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * 到店单（{@code ord_visit*}）的唯一写入口（TDD-主干挂接端口 §2，T6）。与行业无关：{@code visitKind}、
 * {@code payMode}、{@code personClass} 等取值由调用方传入，基座只校验长度并原样保存。
 *
 * <p>防重复：{@code open}/{@code split} 的单号由 {@code (tenant, store, key)} 确定性生成，重放读回原单；
 * {@code attachLines}/{@code moveLines}/{@code merge} 的归属记录号由操作号确定性生成，重放返回当前单；
 * 其余写操作以 {@code expectedVersion} 为围栏，版本不符报 {@code CONFLICT}，由调用方重读后决定。
 * 交易库之外的补做记录归调用方（12-04 用户定：基座只按零售需求建表，V5–V7 不做）。
 *
 * <p>调用方不得处在事务里；每个写操作在交易库的一个事务里完成。
 */
public interface VisitPort {

    String OPEN = "OPEN";
    String FROZEN = "FROZEN";
    String SETTLING = "SETTLING";
    String CLOSED = "CLOSED";
    String MERGED = "MERGED";
    String VOIDED = "VOIDED";
    String TO_CLEAN = "TO_CLEAN";
    String RELEASED = "RELEASED";

    Visit open(Open command);

    Optional<Visit> get(Scope scope, String checkNo);

    List<Visit> list(ListQuery query);

    Visit attachLines(Ref ref, String operationNo, List<LineRef> lines);

    Moved moveLines(Ref source, Ref target, String operationNo, List<LineRef> lines);

    Visit touch(Ref ref);

    Visit updateHeader(Ref ref, Header header);

    Visit saveAttendees(Ref ref, List<AttendeeInput> attendees);

    Visit merge(Ref source, Ref target, String operationNo);

    Moved split(Ref source, String key, String resourceNo, List<LineRef> lines);

    Visit transferResource(Ref ref, String resourceNo);

    Visit freeze(Ref ref, String reason);

    Visit unfreeze(Ref ref);

    Visit beginSettlement(Ref ref);

    Visit close(Ref ref);

    Visit voidVisit(Ref ref, String cancelReason);

    Visit markServiceState(Ref ref, String serviceState);

    record Scope(String tenantNo, String entityNo, String storeNo) {}

    /** 对一张到店单的写：期望版本是围栏，单号与范围定位。 */
    record Ref(Scope scope, String checkNo, long expectedVersion, String actorNo) {}

    record Open(Scope scope, String actorNo, String key, String visitKind, String resourceNo, int partySize,
            String payMode, LocalDate businessDate, String policyNo, String customerRef, String identityKind,
            String appointmentNo, String queueTicketNo, String organizationNo, String menuNo,
            String menuRevisionNo, int guaranteedPersons, Integer maxEntriesPerPerson, Instant startsAt,
            Instant endsAt) {}

    record ListQuery(Scope scope, LocalDate businessDate, List<String> statuses, String resourceNo, int offset,
            int limit) {}

    /** 订单行：{@code batchNo} 是子订单号，{@code lineNo} 是订单行号；{@code sourceSeatNo} 指向同行人编号。 */
    record LineRef(String batchNo, String lineNo, BigDecimal qty, String unit, String sourceSeatNo) {}

    /** 空字段表示不改。 */
    record Header(Integer partySize, String serviceEmployeeNo, String policyNo, String payMode) {}

    /** {@code label} 是同行人的稳定身份：标签不变，同行人编号不变。 */
    record AttendeeInput(String label, String seatNo, String guestRef, String userNo, String personClass,
            String memberCardNo, String status) {}

    record Visit(String checkNo, String tenantNo, String entityNo, String storeNo, String status,
            String serviceState, String visitKind, String resourceNo, int partySize, String payMode,
            LocalDate businessDate, String policyNo, String appointmentNo, String queueTicketNo,
            String serviceEmployeeNo, String freezeReason, String mergedIntoCheckNo, String splitFromCheckNo,
            String cancelReason, Instant openedAt, Instant closedAt, long version, List<Line> lines,
            List<Attendee> attendees) {}

    record Line(String membershipNo, String batchNo, String lineNo, BigDecimal qty, String unit,
            String sourceSeatNo, String operationNo, Instant attachedAt) {}

    record Attendee(String attendeeNo, String label, String seatNo, String guestRef, String userNo,
            String personClass, String memberCardNo, String status) {}

    record Moved(Visit source, Visit target) {}
}
