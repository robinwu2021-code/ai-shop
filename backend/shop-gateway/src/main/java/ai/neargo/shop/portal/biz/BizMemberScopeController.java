package ai.neargo.shop.portal.biz;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.member.service.MemberScopeModels;
import ai.neargo.shop.member.service.MemberScopeQueryService;
import ai.neargo.shop.member.service.MemberScopeService;
import ai.neargo.shop.member.service.MemberService;
import ai.neargo.shop.paybridge.EntitlementScopeResolver;
import ai.neargo.shop.spi.entitlement.EntitlementDefinition.RedemptionScope;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** 在指定门店录入会员 */
@Profile("api")
@RestController
public class BizMemberScopeController {
    private final EntitlementScopeResolver authorization;
    private final MemberService legacy;
    private final MemberScopeService members;
    private final MemberScopeQueryService query;

    public BizMemberScopeController(EntitlementScopeResolver authorization, MemberService legacy,
            MemberScopeService members, MemberScopeQueryService query) {
        this.authorization = authorization;
        this.legacy = legacy;
        this.members = members;
        this.query = query;
    }

    @PostMapping("/biz/stores/{storeNo}/members")
    @PreAuthorize("@perm.canBiz('biz:customer')")
    public MemberScopeModels.Summary create(@PathVariable String storeNo, @RequestBody MemberCreate request) {
        String entity = require(storeNo);
        var actor = SecurityUtils.requireUser();
        return DataScopeContext.executeWithoutScope(() -> {
            var old = legacy.enroll(entity, request.phone(), request.remark(), request.tagNos(), storeNo, actor.userNo());
            var member = members.enroll(actor.tenantNo(), entity, storeNo, old.getPersonNo(), actor.userNo(),
                    request.remark());
            return query.detail(actor.tenantNo(), entity, storeNo, member.scopeMemberNo());
        });
    }

    private String require(String store) {
        var scope = authorization.resolve(new RedemptionScope("STORES", List.of(store)));
        if (!BizContext.current().withStore(store).can(BizPerms.CUSTOMER)) throw BizException.of(ErrorCode.FORBIDDEN);
        return scope.entityNo();
    }

    public record MemberCreate(String phone, String remark, List<String> tagNos) { }
}
