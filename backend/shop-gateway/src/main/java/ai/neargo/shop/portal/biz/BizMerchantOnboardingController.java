package ai.neargo.shop.portal.biz;

import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Phones;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/** Platform registration only; private channel materials stay in independent near-pay. */
@RestController
@Profile("api")
@Validated
public class BizMerchantOnboardingController {
    public record PlatformProfile(
            @NotBlank @Pattern(regexp="COMPANY|SOLE|PERSONAL") String subject,
            @NotBlank @Size(max=128) String name, @Size(max=8) String taxNo,
            @NotBlank @Size(max=64) String owner,
            @NotBlank @Pattern(regexp=Phones.E164) String ownerPhone,
            @NotBlank @Size(max=32) String industry, @Size(max=64) String industryNote) {
        @AssertTrue public boolean isRegistrationValid() {
            return "PERSONAL".equals(subject) || taxNo != null && taxNo.matches("[0-9]{8}");
        }
        @AssertTrue public boolean isOtherIndustryDescribed() {
            return !"OTHER".equals(industry) || industryNote != null && !industryNote.isBlank();
        }
    }
    public record License(@NotBlank @Pattern(regexp="COMPANY_REGISTRATION|BUSINESS_REGISTRATION") String type,
            @NotBlank @Pattern(regexp="[A-Za-z0-9_-]+/_ENTITY/qual/[A-Za-z0-9_/-]+\\.[A-Za-z0-9]+") String assetKey) {}
    public record Submit(@Size(max=64) String entityNo, @Size(max=64) String storeNo,
            @NotNull @Valid PlatformProfile profile, @NotNull @Size(max=1) List<@NotNull @Valid License> licenses,
            @NotNull @AssertTrue Boolean agreed, @Null Object settleAccount, @Size(max=0) List<Object> channels) {
        @AssertTrue public boolean isPlatformLicenseComplete() {
            if (profile == null || licenses == null) return true;
            if ("PERSONAL".equals(profile.subject())) return licenses.isEmpty();
            String type = "COMPANY".equals(profile.subject()) ? "COMPANY_REGISTRATION" : "BUSINESS_REGISTRATION";
            return licenses.size() == 1 && licenses.getFirst() != null && type.equals(licenses.getFirst().type());
        }
    }
    public record Submission(String entityNo, String applyNo, String applyStatus, long agreedAt,
                             boolean replayed, boolean revised, String nextStep) {}

    /**
     * 旧入驻送审已停用（台湾 P0 S5a）：主体资料改走 near-pay 主体草稿（{@code /biz/entity/**}），
     * {@code mch_entity_apply} 不再写入。旧 App 收到 {@code CLIENT_UPGRADE_REQUIRED} 进升级页。
     */
    @PostMapping("/biz/merchant/onboarding")
    @PreAuthorize("@perm.canBiz('biz:finance')")
    public Submission submit(@RequestBody @Valid Submit req, HttpServletRequest request) {
        throw new BizDetailedException(ErrorCode.CLIENT_UPGRADE_REQUIRED, Map.of("reason", "LEGACY_ONBOARDING_READ_ONLY"));
    }
}
