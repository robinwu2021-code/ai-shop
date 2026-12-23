package ai.neargo.shop.beauty.api.mp;

import ai.neargo.shop.beauty.config.ConditionalOnBeautyWebEnabled;
import ai.neargo.shop.beauty.dto.PublicStaffVO;
import ai.neargo.shop.beauty.service.StaffDirectoryService;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 顾客选技师用的名单，与查可约时段一样不用登录（TDD-美业顾客预约后端补齐）。 */
@RestController("beautyMpStaffController")
@Validated
@ConditionalOnBeautyWebEnabled
@Profile("api")
public class MpStaffController {
    private final ObjectProvider<StaffDirectoryService> staff;

    public MpStaffController(ObjectProvider<StaffDirectoryService> staff) {
        this.staff = staff;
    }

    /** 本店对顾客公开、约得到的技师。 */
    @GetMapping("/mp/x/beauty/staff/list")
    public List<PublicStaffVO> listPublicStaff(@RequestParam @NotBlank @Size(max = 32) String storeNo) {
        return staff.getObject().listPublic(storeNo);
    }
}
