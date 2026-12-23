package ai.neargo.shop.merchant.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * Administrative projection with business keys; no contact reference, physical ID or permission grant.
 *
 * @param account 绑定的登录账号；没绑明确回 null，App 靠有没有这个键分辨「没绑」和「旧后端」
 */
public record PersonnelVO(String personnelNo, String displayName, String avatarRef, String status,
        long revision, List<Assignment> assignments,
        @JsonInclude(JsonInclude.Include.ALWAYS) Account account) {
    public PersonnelVO {
        assignments = List.copyOf(assignments);
    }
    /** 认人用的几项，不带手机和 Email；{@code displayName} 店主没设时为空。 */
    public record Account(String accountNo, String displayName, String employeeCode, boolean owner, String status) { }
    public record Assignment(String assignmentNo, String storeNo, OffsetDateTime validFrom, OffsetDateTime validTo,
            boolean publicVisible, String levelCode, int sortOrder, String status, List<String> positions) {
        public Assignment { positions = List.copyOf(positions); }
    }
}
