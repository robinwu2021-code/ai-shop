package ai.neargo.shop.beauty.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizContextFilter;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.beauty.config.ConditionalOnBeautyWebEnabled;
import ai.neargo.shop.beauty.dto.ArrivalVO;
import ai.neargo.shop.beauty.dto.CheckInReq;
import ai.neargo.shop.beauty.dto.ReceiveWalkInReq;
import ai.neargo.shop.beauty.dto.ReceptionExceptionItemVO;
import ai.neargo.shop.beauty.dto.ReceptionExceptionReq;
import ai.neargo.shop.beauty.dto.ReceptionExceptionVO;
import ai.neargo.shop.beauty.dto.ResolveReceptionExceptionReq;
import ai.neargo.shop.beauty.dto.WalkInVO;
import ai.neargo.shop.beauty.service.ReceptionService;
import ai.neargo.shop.spi.user.StoreDirectoryPort;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Current authenticated identity and trusted store scope are the only authority passed to owners.
 */
@RestController("beautyBizReceptionController")
@Validated
@ConditionalOnBeautyWebEnabled
@Profile("api")
@RequestMapping("/biz/x/beauty")
public class BizReceptionController {
    private final ObjectProvider<ReceptionService> receptionService;
    private final ObjectProvider<StoreDirectoryPort> directories;

    /** Lazy API dependencies keep disabled and ops assembly free of business writers. */
    public BizReceptionController(
            ObjectProvider<ReceptionService> receptionService,
            ObjectProvider<StoreDirectoryPort> directories) {
        this.receptionService = receptionService;
        this.directories = directories;
    }

    /** Delegates CHECK_IN without creating alternative business state or authority. */
    @PostMapping("/arrival/create")
    public ArrivalVO checkIn(
            @Valid @RequestBody CheckInReq req,
            @RequestHeader("Idempotency-Key") @Size(max = 128)
                    @Pattern(regexp = BookingStoreScope.KEY) String idempotencyKey,
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false)
                    String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return receptionService
                .getObject()
                .checkIn(
                        BizContext.requireMerchantNo(),
                        BizContext.requireStoreNo(),
                        SecurityUtils.currentUserNo(),
                        req,
                        idempotencyKey);
    }

    /** Delegates RECEIVE_WALK_IN without creating alternative business state or authority. */
    @PostMapping("/walk-in/create")
    public WalkInVO receiveWalkIn(
            @Valid @RequestBody ReceiveWalkInReq req,
            @RequestHeader("Idempotency-Key") @Size(max = 128)
                    @Pattern(regexp = BookingStoreScope.KEY) String idempotencyKey,
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false)
                    String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        BookingStoreScope.requireBodyStore(req.storeNo());
        return receptionService
                .getObject()
                .receiveWalkIn(
                        BizContext.requireMerchantNo(),
                        BizContext.requireStoreNo(),
                        SecurityUtils.currentUserNo(),
                        req,
                        idempotencyKey);
    }

    /** Delegates COORDINATE_EXCEPTION without creating alternative business state or authority. */
    @PostMapping("/reception-exception/create")
    public ReceptionExceptionVO coordinateReceptionException(
            @Valid @RequestBody ReceptionExceptionReq req,
            @RequestHeader("Idempotency-Key") @Size(max = 128)
                    @Pattern(regexp = BookingStoreScope.KEY) String idempotencyKey,
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false)
                    String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return receptionService
                .getObject()
                .coordinateReceptionException(
                        BizContext.requireMerchantNo(),
                        BizContext.requireStoreNo(),
                        SecurityUtils.currentUserNo(),
                        req,
                        idempotencyKey);
    }

    /** 接待异常，新的在前，最多 100 条；默认只给没了结的。 */
    @GetMapping("/reception-exception/list")
    public List<ReceptionExceptionItemVO> listReceptionExceptions(
            @RequestParam(defaultValue = "true") boolean open,
            @RequestParam(required = false) @Size(min = 1, max = 32) String appointmentNo,
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return receptionService.getObject().listReceptionExceptions(BizContext.requireMerchantNo(),
                BizContext.requireStoreNo(), SecurityUtils.currentUserNo(), open, appointmentNo);
    }

    /** 记下一条异常怎么处理的；重复提交无害，不要幂等键。 */
    @PostMapping("/reception-exception/resolve")
    public ReceptionExceptionVO resolveReceptionException(
            @Valid @RequestBody ResolveReceptionExceptionReq req,
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return receptionService.getObject().resolveReceptionException(BizContext.requireMerchantNo(),
                BizContext.requireStoreNo(), SecurityUtils.currentUserNo(), req);
    }
}
