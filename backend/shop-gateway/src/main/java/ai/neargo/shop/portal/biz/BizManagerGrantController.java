package ai.neargo.shop.portal.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchantbridge.impl.ManagerGrantService;
import ai.neargo.shop.merchantbridge.impl.ManagerGrantService.Method;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 店长授权（06 号契约 §6.1，TDD-POS统一登录与角色权限 S-4）。调用者是收银机上已登录的店员（申请人），
 * 在线签发与离线补报都一样：body 的 requesterNo 必须是他本人；门店取会话当前门店，body 的 storeNo 必须与它一致。业务错误按本仓库约定 HTTP 200 + {@code code}，原因在 {@code data.reason}。
 */
@Profile("api")
@RestController
public class BizManagerGrantController {

    private final ManagerGrantService grants;

    public BizManagerGrantController(ManagerGrantService grants) {
        this.grants = grants;
    }

    public record IssueBody(@NotBlank @Size(max = 32) String storeNo,
                            @NotBlank @Size(max = 64) @Pattern(regexp = "[a-z][a-z0-9:_.-]{1,63}") String perm,
                            @NotBlank @Size(max = 32) String requesterNo,
                            @NotNull Method method,
                            /** PASSWORD：店长手机号或邮箱；PIN：店长员工号（mch_account_no） */
                            @NotBlank @Size(max = 191) String principal,
                            @NotBlank @Size(max = 72) String credential) {}

    public record OfflineBody(@NotBlank @Size(max = 32) String storeNo,
                              @NotBlank @Size(max = 64) @Pattern(regexp = "[A-Za-z0-9_.:-]{1,64}") String grantLocalId,
                              @NotBlank @Size(max = 64) @Pattern(regexp = "[a-z][a-z0-9:_.-]{1,63}") String perm,
                              @NotBlank @Size(max = 32) String requesterNo,
                              @NotBlank @Size(max = 32) String approverNo,
                              @NotNull Instant at,
                              @Size(max = 64) String orderNo) {}

    @PreAuthorize("@perm.memberOfSelectedStore(#body.storeNo())")
    @PostMapping("/biz/auth/manager-grants")
    public ManagerGrantService.Issued issue(@RequestBody @Valid IssueBody body) {
        var user = SecurityUtils.requireUser();
        return grants.issue(new ManagerGrantService.Issue(user.tenantNo(), BizContext.requireMerchantNo(),
                store(body.storeNo()), user, body.perm(), body.requesterNo(), body.method(), body.principal(),
                body.credential()));
    }

    @PreAuthorize("@perm.memberOfSelectedStore(#body.storeNo())")
    @PostMapping("/biz/auth/manager-grants/offline")
    public ManagerGrantService.Recorded offline(@RequestBody @Valid OfflineBody body) {
        var user = SecurityUtils.requireUser();
        return grants.recordOffline(new ManagerGrantService.Offline(user.tenantNo(), BizContext.requireMerchantNo(),
                store(body.storeNo()), user, body.grantLocalId(), body.perm(), body.requesterNo(), body.approverNo(),
                body.at(), body.orderNo()));
    }

    private static String store(String storeNo) {
        if (!storeNo.equals(BizContext.requireStoreNo())) throw BizException.of(ErrorCode.FORBIDDEN);
        return storeNo;
    }
}
