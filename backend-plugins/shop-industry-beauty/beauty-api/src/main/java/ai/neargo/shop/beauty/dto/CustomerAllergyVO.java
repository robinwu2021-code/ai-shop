package ai.neargo.shop.beauty.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;

/**
 * 顾客的过敏提醒（TDD-美业过敏提醒 §2.3）。「没有纪录」不等于「不过敏」，读不到也不当成没有。
 *
 * @param text          只有 {@link #RECORDED} 有
 * @param revision      保存、删除时带回来；没有纪录时为空，保存时传 0
 * @param updatedByName 最后改的人；查不到姓名为空
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CustomerAllergyVO(String state, String text, Long revision, Instant updatedAt, String updatedByName,
        boolean canEdit, boolean canDelete) {
    public static final String RECORDED = "RECORDED";
    /** 没人填过，或已删除。 */
    public static final String NONE = "NONE";
    /** 这位顾客没有登记（或会员没有顾客账号），存不了。 */
    public static final String UNREGISTERED = "UNREGISTERED";
    /** 暂时读不到；只出现在技师的任务清单里，单独读时直接报错。 */
    public static final String UNAVAILABLE = "UNAVAILABLE";

    /** 没有内容可给的状态。 */
    public static CustomerAllergyVO empty(String state, boolean canEdit) {
        return new CustomerAllergyVO(state, null, null, null, null, canEdit, false);
    }

    @Override public String toString() { return "CustomerAllergyVO[REDACTED]"; }
}
