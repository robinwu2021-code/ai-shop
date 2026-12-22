package ai.neargo.shop.member.service;

import ai.neargo.shop.spi.member.MemberOperatingScopePort;
import ai.neargo.shop.spi.user.MemberIdentityFactsPort;

/** Membership operations preserve canonical identity and the current store or brand scope. */
public interface MemberScopeService {
    /**
     * 范围会员的表在不在当前会员营销库里。范围会员是入会主路径的派生同步：不在时主路径跳过同步，
     * 入会与认领照常；直接用范围会员的入口（按店储值选顾客、品牌券受众）不看它，缺表照常报错。
     */
    boolean available();

    /** Resolve the current canonical operating scope and reject inconsistent ownership. */
    MemberOperatingScopePort.Scope scope(String tenant,String entity,String store);

    /** Require consistent canonical customer identity before membership work. */
    MemberIdentityFactsPort.Identity identity(String tenant,String customer);

    /** Enroll only the canonical customer under the locked current operating scope. */
    MemberScopeModels.ScopeMember enroll(String tenant,String entity,String store,String customer,String actor,String remark);

    /** Reject access unless the current scope or membership satisfies the original rules. */
    MemberScopeModels.ScopeMember require(String tenant,String entity,String store,String no);

    /** Link a legacy member only from explicit matching customer and source-store evidence. */
    void linkLegacy(String tenant,String legacyNo,String memberNo,String sourceStore,String actor);

    /** Activate only memberships whose canonical customer has a verified user identity. */
    void claim(String tenant,String customer);

    /** Read the source store name only within the currently resolved operating scope. */
    String sourceName(String tenant,String entity,String store,String source);

    /** Resolve the customer’s membership inside the current operating scope. */
    MemberScopeModels.ScopeMember byCustomer(String tenant,String entity,String store,String customer);

    /** Import only legacy memberships backed by explicit verified source-store evidence. */
    long importLegacy(String tenant,String entity,String store,String actor);
}
