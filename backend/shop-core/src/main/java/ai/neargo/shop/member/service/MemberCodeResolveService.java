package ai.neargo.shop.member.service;

import ai.neargo.shop.member.dto.MemberCodeScope;
import ai.neargo.shop.member.dto.MemberCodeViews.CustomerReference;
import ai.neargo.shop.member.dto.MemberCodeViews.MemberCodeView;
import ai.neargo.shop.member.dto.MemberCodeViews.ResolvedMemberCode;
import ai.neargo.shop.spi.member.CustomerIdentityPort.ResolvedCustomer;

/** Identification only: callers must never interpret a successful scan as customer spending authorization. */
public interface MemberCodeResolveService {
    /** Only the original MEMBER_CODE ticket can prove the currently authenticated consumer. */
    ResolvedCustomer requireConsumerProof(String tenantNo, String userNo, String memberCode);

    /** Resolve active scoped membership without minting a proof or purchase acceptance. */
    ResolvedCustomer requireCounterReference(MemberCodeScope scope, String memberNo);

    MemberCodeView issue(String tenantNo, String userNo);

    /** 扫会员码：给顾客引用，以及他在这家店的会员号（报价用） */
    ResolvedMemberCode resolve(MemberCodeScope scope, String memberCode);

    CustomerReference selectCustomer(MemberCodeScope scope,String customerNo,String userNo);

    CustomerReference selectScopedCustomer(MemberCodeScope scope,String scopeMemberNo);
    /** New guest claims fail closed for legacy references lacking the authenticated actor namespace. */
    ResolvedCustomer requireGuestClaimReference(MemberCodeScope scope, String customerRef);

    ResolvedCustomer requireReference(MemberCodeScope scope, String customerRef);
}
