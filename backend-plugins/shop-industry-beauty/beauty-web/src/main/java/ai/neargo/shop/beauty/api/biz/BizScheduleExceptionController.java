package ai.neargo.shop.beauty.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizContextFilter;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.beauty.config.ConditionalOnBeautyWebEnabled;
import ai.neargo.shop.beauty.dto.AffectedAppointmentQuery;
import ai.neargo.shop.beauty.dto.AffectedAppointmentVO;
import ai.neargo.shop.beauty.dto.CancelScheduleExceptionReq;
import ai.neargo.shop.beauty.dto.CreateScheduleExceptionReq;
import ai.neargo.shop.beauty.dto.ScheduleExceptionVO;
import ai.neargo.shop.beauty.service.ScheduleExceptionService;
import ai.neargo.shop.spi.user.StoreDirectoryPort;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 技师请假、整店停约与受影响的预约（TDD-美业请假与停用技师）。设与撤要店铺管理；受影响列表与预约列表同权，在服务层判。 */
@RestController
@Validated
@ConditionalOnBeautyWebEnabled
@Profile("api")
@RequestMapping("/biz/x/beauty")
public class BizScheduleExceptionController {
    private static final String STORE = BizContextFilter.STORE_HEADER;
    private static final String MANAGE = "@perm.canBiz('biz:store')";
    private final ObjectProvider<ScheduleExceptionService> services;
    private final ObjectProvider<StoreDirectoryPort> directories;

    public BizScheduleExceptionController(ObjectProvider<ScheduleExceptionService> services,
            ObjectProvider<StoreDirectoryPort> directories) {
        this.services = services;
        this.directories = directories;
    }

    /** 本店还没结束的请假与停约。 */
    @GetMapping("/schedule-exception/list")
    @PreAuthorize(MANAGE)
    public List<ScheduleExceptionVO> list(@RequestHeader(value = STORE, required = false) String requestedStore) {
        return at(requestedStore).list(BizContext.requireMerchantNo(), BizContext.requireStoreNo());
    }

    @PostMapping("/schedule-exception/create")
    @PreAuthorize(MANAGE)
    public ScheduleExceptionVO create(@Valid @RequestBody CreateScheduleExceptionReq req,
            @RequestHeader("Idempotency-Key") @Size(max = 128)
                    @Pattern(regexp = BookingStoreScope.KEY) String idempotencyKey,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        return at(requestedStore).create(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), req, idempotencyKey);
    }

    @PostMapping("/schedule-exception/cancel")
    @PreAuthorize(MANAGE)
    public void cancel(@Valid @RequestBody CancelScheduleExceptionReq req,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        at(requestedStore).cancel(BizContext.requireMerchantNo(), BizContext.requireStoreNo(), req.exceptionNo());
    }

    /** 受影响的预约：带日期时刻、只带 {@code personnelNo}、都不带，三种查法见 {@link AffectedAppointmentQuery}。 */
    @GetMapping("/affected-appointment/list")
    public List<AffectedAppointmentVO> affected(@Valid @ModelAttribute AffectedAppointmentQuery query,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        return at(requestedStore).affected(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), query);
    }

    private ScheduleExceptionService at(String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return services.getObject();
    }
}
