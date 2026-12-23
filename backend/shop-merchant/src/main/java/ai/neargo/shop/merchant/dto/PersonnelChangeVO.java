package ai.neargo.shop.merchant.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Persisted business result for durable command replay; no operation grants another identity.
 *
 * @param accountEffect 绑定的账号怎么样了：{@link #ACCOUNT_NONE} 没动、{@link #ACCOUNT_DISABLED} 一起停了、
 *                      {@link #OWNER_ACCOUNT_KEPT} 绑的是店主，只停了人员。字段加上之前存下的回执为空
 */
public record PersonnelChangeVO(String personnelNo, long revision, String status, boolean accountDisabled,
        @JsonInclude(JsonInclude.Include.NON_NULL) String accountEffect) {
    public static final String ACCOUNT_NONE = "NONE";
    public static final String ACCOUNT_DISABLED = "DISABLED";
    public static final String OWNER_ACCOUNT_KEPT = "OWNER_KEPT";
}
