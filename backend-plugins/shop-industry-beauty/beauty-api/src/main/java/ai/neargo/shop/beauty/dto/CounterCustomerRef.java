package ai.neargo.shop.beauty.dto;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

import com.fasterxml.jackson.annotation.JsonAnySetter;

/** 柜台送审的顾客：会员带会员号；临客带临客号与登记时拿到的凭证（不落库、不进日志）。 */
public record CounterCustomerRef(String kind, String memberNo, String guestNo, String claimToken) {
    /** 会员。 */
    public static final String USER = "USER";
    /** 临客。 */
    public static final String GUEST = "GUEST";
    /** 已认领的临客。 */
    public static final String CLAIMED_GUEST = "CLAIMED_GUEST";

    public CounterCustomerRef {
        boolean member = USER.equals(kind) && bounded(memberNo, 64) && guestNo == null && claimToken == null;
        boolean guest = (GUEST.equals(kind) || CLAIMED_GUEST.equals(kind)) && memberNo == null
                && bounded(guestNo, 32) && claimToken != null && claimToken.matches("[A-Za-z0-9_-]{43}");
        if (!member && !guest) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
    }

    @JsonAnySetter
    public void unknown(String field, Object value) {
        throw BizException.of(ErrorCode.BAD_REQUEST);
    }

    @Override
    public String toString() {
        return "CounterCustomerRef[REDACTED]";
    }

    private static boolean bounded(String value, int limit) {
        return value != null && !value.isBlank() && value.length() <= limit && value.equals(value.strip());
    }
}
