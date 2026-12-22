package ai.neargo.shop.member.service;

import ai.neargo.shop.spi.member.MemberOperatingScopePort;
import ai.neargo.shop.spi.user.MemberIdentityFactsPort;

/** 品牌、门店范围的会员（{@code mbr_member} 里非 ENTITY 的行）：先认定当前门店的范围，再按范围读写。 */
public interface MemberScopeService {
    /** Resolve the current canonical operating scope and reject inconsistent ownership. */
    MemberOperatingScopePort.Scope scope(String tenant,String entity,String store);

    /** Require consistent canonical customer identity before membership work. */
    MemberIdentityFactsPort.Identity identity(String tenant,String customer);

    /** Enroll only the canonical customer under the locked current operating scope. */
    MemberScopeModels.ScopeMember enroll(String tenant,String entity,String store,String customer,String actor,String remark);

    /** Reject access unless the current scope or membership satisfies the original rules. */
    MemberScopeModels.ScopeMember require(String tenant,String entity,String store,String no);

    /** Read the source store name only within the currently resolved operating scope. */
    String sourceName(String tenant,String entity,String store,String source);

    /** Resolve the customer’s membership inside the current operating scope. */
    MemberScopeModels.ScopeMember byCustomer(String tenant,String entity,String store,String customer);

    /** 主体会员补出当前范围的行：存量主体行拿不到「门店属于哪个品牌」，迁移补不了，只能用到时补。返回身份冲突的人数 */
    long importLegacy(String tenant,String entity,String store,String actor);
}
