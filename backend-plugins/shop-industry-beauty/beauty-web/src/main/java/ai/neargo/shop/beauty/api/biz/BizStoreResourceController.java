package ai.neargo.shop.beauty.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizContextFilter;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.beauty.config.ConditionalOnBeautyWebEnabled;
import ai.neargo.shop.beauty.dto.CreateStoreResourceReq;
import ai.neargo.shop.beauty.dto.PersonnelSkillsVO;
import ai.neargo.shop.beauty.dto.StoreResourceVO;
import ai.neargo.shop.beauty.dto.UpdatePersonnelSkillsReq;
import ai.neargo.shop.beauty.dto.UpdateStoreResourceReq;
import ai.neargo.shop.beauty.dto.UpdateWeeklyScheduleReq;
import ai.neargo.shop.beauty.dto.WeeklyScheduleVO;
import ai.neargo.shop.beauty.service.StoreResourceService;
import ai.neargo.shop.spi.user.StoreDirectoryPort;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 店长维护本店的房间、每周班表与技师技能（TDD-美业加项撤单与排班维护）；与门店设置同一权限。 */
@RestController
@Validated
@ConditionalOnBeautyWebEnabled
@Profile("api")
@RequestMapping("/biz/x/beauty")
@PreAuthorize("@perm.canBiz('biz:store')")
public class BizStoreResourceController {
    private static final String STORE = BizContextFilter.STORE_HEADER;
    private final ObjectProvider<StoreResourceService> services;
    private final ObjectProvider<StoreDirectoryPort> directories;

    public BizStoreResourceController(ObjectProvider<StoreResourceService> services,
            ObjectProvider<StoreDirectoryPort> directories) {
        this.services = services;
        this.directories = directories;
    }

    /** 本店的房间、座位、设备，含停用的。 */
    @GetMapping("/resource/list")
    public List<StoreResourceVO> resources(@RequestHeader(value = STORE, required = false) String requestedStore) {
        return at(requestedStore).resources(BizContext.requireMerchantNo(), BizContext.requireStoreNo());
    }

    @PostMapping("/resource/create")
    public StoreResourceVO createResource(@Valid @RequestBody CreateStoreResourceReq req,
            @RequestHeader("Idempotency-Key") @Size(max = 128)
                    @Pattern(regexp = BookingStoreScope.KEY) String idempotencyKey,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        return at(requestedStore).createResource(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), req, idempotencyKey);
    }

    @PostMapping("/resource/update")
    public StoreResourceVO updateResource(@Valid @RequestBody UpdateStoreResourceReq req,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        return at(requestedStore).updateResource(BizContext.requireMerchantNo(), BizContext.requireStoreNo(), req);
    }

    /** 每周班表：{@code ?personnelNo=} 或 {@code ?resourceNo=}，只给一个。 */
    @GetMapping("/schedule/get")
    public WeeklyScheduleVO schedule(@RequestParam(required = false) @Size(min = 1, max = 32) String personnelNo,
            @RequestParam(required = false) @Size(min = 1, max = 32) String resourceNo,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        return at(requestedStore).schedule(BizContext.requireMerchantNo(), BizContext.requireStoreNo(), personnelNo,
                resourceNo);
    }

    @PostMapping("/schedule/update")
    public WeeklyScheduleVO updateSchedule(@Valid @RequestBody UpdateWeeklyScheduleReq req,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        return at(requestedStore).updateSchedule(BizContext.requireMerchantNo(), BizContext.requireStoreNo(), req);
    }

    @GetMapping("/skill/list")
    public PersonnelSkillsVO skills(@RequestParam @NotBlank @Size(max = 32) String personnelNo,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        return at(requestedStore).skills(BizContext.requireMerchantNo(), BizContext.requireStoreNo(), personnelNo);
    }

    @PostMapping("/skill/update")
    public PersonnelSkillsVO updateSkills(@Valid @RequestBody UpdatePersonnelSkillsReq req,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        return at(requestedStore).updateSkills(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), req);
    }

    private StoreResourceService at(String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return services.getObject();
    }
}
