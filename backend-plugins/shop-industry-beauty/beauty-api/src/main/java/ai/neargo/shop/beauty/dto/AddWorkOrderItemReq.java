package ai.neargo.shop.beauty.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.OffsetDateTime;

/**
 * 到店后加一项（TDD-美业加项撤单与排班维护）：不给技师时谁有空谁做；不给开始时间时接在还没做完的项目后面。
 * 时长、价格与资源由服务端定。{@code requestedPersonnelNo} 是顾客指定的技师，店员安排的不算，没指定为空。
 *
 * <p>后三项是店员代顾客确认（TDD-美业顾客自助付款与加项确认 §2.6），门店没开加项确认时都可以不给。
 *
 * @param confirmReason 代确认的原因；{@link #OTHER} 要写 {@code confirmNote}
 * @param proposalNo 代确认的是哪一条待确认的加项；给了就照那一条的技师与时间加，{@code skuNo} 要与它相同
 */
public record AddWorkOrderItemReq(@Min(0) long expectedRevision, @NotBlank @Size(max = 32) String skuNo,
        @Size(min = 1, max = 32) String personnelNo, OffsetDateTime startAt,
        @Size(min = 1, max = 32) String requestedPersonnelNo,
        @Pattern(regexp = "VERBAL|NO_PHONE|OTHER") String confirmReason,
        @Size(max = 200) String confirmNote, @Size(min = 1, max = 32) String proposalNo) {
    /** 口头同意。 */
    public static final String VERBAL = "VERBAL";
    /** 不方便用手机。 */
    public static final String NO_PHONE = "NO_PHONE";
    /** 其他，要写说明。 */
    public static final String OTHER = "OTHER";

    public AddWorkOrderItemReq(long expectedRevision, String skuNo, String personnelNo, OffsetDateTime startAt,
            String requestedPersonnelNo) {
        this(expectedRevision, skuNo, personnelNo, startAt, requestedPersonnelNo, null, null, null);
    }

    public AddWorkOrderItemReq(long expectedRevision, String skuNo, String personnelNo, OffsetDateTime startAt) {
        this(expectedRevision, skuNo, personnelNo, startAt, null);
    }

    @JsonIgnore
    @AssertTrue
    public boolean isOtherExplained() {
        return !OTHER.equals(confirmReason) || confirmNote != null && !confirmNote.isBlank();
    }
}
