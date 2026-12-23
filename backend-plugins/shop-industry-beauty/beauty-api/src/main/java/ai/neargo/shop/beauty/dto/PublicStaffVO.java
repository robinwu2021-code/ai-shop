package ai.neargo.shop.beauty.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * 顾客选技师用的一位技师，不用登录就能看到，所以只有称呼和会做的项目。
 *
 * @param name     没填称呼的为空
 * @param services 会做的项目，至少一项
 */
public record PublicStaffVO(String personnelNo, @JsonInclude(JsonInclude.Include.NON_NULL) String name,
        List<StaffBriefVO.Skill> services) {
    public PublicStaffVO {
        services = List.copyOf(services);
    }
}
