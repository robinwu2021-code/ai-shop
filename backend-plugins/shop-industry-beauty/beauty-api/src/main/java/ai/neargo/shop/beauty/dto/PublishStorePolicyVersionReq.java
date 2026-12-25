package ai.neargo.shop.beauty.dto;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.Set;
import java.util.TreeSet;

/** Typed P1 policy command; identity is supplied by the authenticated entry rather than the request. */
public record PublishStorePolicyVersionReq(Long expectedRevision, OffsetDateTime validFrom, Policy policy) {
    public PublishStorePolicyVersionReq {
        if (expectedRevision == null || expectedRevision < 0 || validFrom == null || policy == null) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        validFrom = validFrom.withOffsetSameInstant(ZoneOffset.UTC).truncatedTo(ChronoUnit.MILLIS);
    }

    /**
     * Only the approved prepaid single-service mode is accepted in this first slice.
     *
     * @param capabilities 门店开的能力（{@link #CHECKOUT_BENEFIT}、{@link #CUSTOMER_PAY}、{@link #ITEM_CONFIRM}）；发布时不带 = 不改，读取时总有值
     */
    public record Policy(Integer bookingAheadDays, CancellationRule cancelRule, Set<String> allowedModes,
            @JsonInclude(JsonInclude.Include.NON_NULL) Set<String> capabilities) {
        /** 结账能用活动、券和改价（TDD-美业优惠券与改价 §2.6） */
        public static final String CHECKOUT_BENEFIT = "CHECKOUT_BENEFIT";
        /** 顾客能自己付预约和服务单（TDD-美业顾客自助付款与加项确认 §2.7） */
        public static final String CUSTOMER_PAY = "CUSTOMER_PAY";
        /** 中途加项要顾客确认（同上） */
        public static final String ITEM_CONFIRM = "ITEM_CONFIRM";
        private static final Set<String> CAPABILITIES = Set.of(CHECKOUT_BENEFIT, CUSTOMER_PAY, ITEM_CONFIRM);

        public Policy(Integer bookingAheadDays, CancellationRule cancelRule, Set<String> allowedModes) {
            this(bookingAheadDays, cancelRule, allowedModes, null);
        }

        public Policy {
            if (bookingAheadDays == null || bookingAheadDays < 0 || cancelRule == null || allowedModes == null
                    || !allowedModes.equals(Set.of("PREPAID_SINGLE"))) {
                throw BizException.of(ErrorCode.BAD_REQUEST);
            }
            allowedModes = Collections.unmodifiableSet(new TreeSet<>(allowedModes));
            if (capabilities != null) {
                if (!CAPABILITIES.containsAll(capabilities)) throw BizException.of(ErrorCode.BAD_REQUEST);
                capabilities = Collections.unmodifiableSet(new TreeSet<>(capabilities));
            }
        }
    }

    /** Cancellation configuration does not authorize a refund or an asset reversal. */
    public record CancellationRule(Integer freeCancelBeforeMinutes, Boolean allowCustomerCancel) {
        public CancellationRule {
            if (freeCancelBeforeMinutes == null || freeCancelBeforeMinutes < 0 || allowCustomerCancel == null) {
                throw BizException.of(ErrorCode.BAD_REQUEST);
            }
        }
    }
}
