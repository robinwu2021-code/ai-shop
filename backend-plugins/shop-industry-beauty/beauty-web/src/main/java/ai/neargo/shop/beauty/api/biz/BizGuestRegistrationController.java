package ai.neargo.shop.beauty.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizContextFilter;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.beauty.api.biz.NoIdBodies.GuestTarget;
import ai.neargo.shop.beauty.config.ConditionalOnBeautyWebEnabled;
import ai.neargo.shop.beauty.dto.ClaimGuestReq;
import ai.neargo.shop.beauty.dto.GuestClaimVO;
import ai.neargo.shop.beauty.dto.GuestRegistrationVO;
import ai.neargo.shop.beauty.dto.RegisterGuestReq;
import ai.neargo.shop.beauty.service.GuestRegistrationService;
import ai.neargo.shop.spi.user.StoreDirectoryPort;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Current authenticated identity and trusted store scope are the only authority passed to owners.
 */
@RestController("beautyBizGuestRegistrationController")
@Validated
@ConditionalOnBeautyWebEnabled
@Profile("api")
@RequestMapping("/biz/x/beauty")
public class BizGuestRegistrationController {
    private static final String STORE = BizContextFilter.STORE_HEADER;
    private final ObjectProvider<GuestRegistrationService> guestRegistrationService;
    private final ObjectProvider<StoreDirectoryPort> directories;

    /** Lazy API dependencies keep disabled and ops assembly free of business writers. */
    public BizGuestRegistrationController(
            ObjectProvider<GuestRegistrationService> guestRegistrationService,
            ObjectProvider<StoreDirectoryPort> directories) {
        this.guestRegistrationService = guestRegistrationService;
        this.directories = directories;
    }

    /** Delegates REGISTER_GUEST without creating alternative business state or authority. */
    @PostMapping("/guest-registrations")
    public GuestRegistrationVO registerGuest(
            @Valid @RequestBody RegisterGuestReq req,
            @RequestHeader("Idempotency-Key") @Size(max = 128)
                    @Pattern(regexp = BookingStoreScope.KEY) String idempotencyKey,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return guestRegistrationService.getObject().registerGuest(BizContext.requireMerchantNo(),
                BizContext.requireStoreNo(), SecurityUtils.currentUserNo(), req, idempotencyKey);
    }

    /** 认领临时顾客：body {@code {guestNo, verifiedIdentity, claimToken}}。 */
    @PostMapping("/guest-registration/claims")
    public GuestClaimVO claimGuest(
            @Valid @RequestBody GuestTarget<ClaimGuestReq> req,
            @RequestHeader("Idempotency-Key") @Size(max = 128)
                    @Pattern(regexp = BookingStoreScope.KEY) String idempotencyKey,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        return claim(req.getGuestNo(), req.getBody(), idempotencyKey, requestedStore);
    }

    /** 旧路径（编号在路径里），弃用。 */
    @Deprecated
    @PostMapping("/guest-registrations/{guestNo}/claims")
    public GuestClaimVO legacyClaimGuest(
            @PathVariable("guestNo") @NotBlank @Size(max = 32) String guestNo,
            @Valid @RequestBody ClaimGuestReq req,
            @RequestHeader("Idempotency-Key") @Size(max = 128)
                    @Pattern(regexp = BookingStoreScope.KEY) String idempotencyKey,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        return claim(guestNo, req, idempotencyKey, requestedStore);
    }

    private GuestClaimVO claim(String guestNo, ClaimGuestReq req, String key, String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return guestRegistrationService.getObject().claimGuest(BizContext.requireMerchantNo(),
                BizContext.requireStoreNo(), SecurityUtils.currentUserNo(), guestNo, req, key);
    }
}
