package ai.neargo.shop.commercebridge;

import ai.neargo.commerce.api.common.*;
import ai.neargo.commerce.persistence.JdbcWriteGuard;
import ai.neargo.shop.auth.*;
import ai.neargo.shop.common.*;
import ai.neargo.shop.merchant.service.MerchantStoreCreation;

import org.springframework.jdbc.core.JdbcTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import javax.sql.DataSource;

/** Resolves the validated B-app account and reads membership on the host transaction connection. */
final class HostStoreCreationAuthority
        implements MerchantStoreCreation.Session {
    private final DataSource ds;
    private final JdbcTemplate jdbc;
    private final PermChecker operatorPermissions;

    HostStoreCreationAuthority(DataSource ds, PermChecker operatorPermissions) {
        this.operatorPermissions=operatorPermissions;
        this.ds = ds;
        jdbc = new JdbcTemplate(ds);
    }

    private ActorContext authenticated() {
        var user = SecurityUtils.requireUser();
        boolean operator=user.realm()==Realm.OPERATOR && user.subjectKind()==ai.neargo.auth.store.SubjectKind.OPS;
        if (!"MAIN".equals(user.tenantNo()) || (operator
                ? !operatorPermissions.can(Perms.MERCHANT_APPLY_AUDIT)
                : user.realm()!=Realm.MERCHANT || (user.subjectKind()!=ai.neargo.auth.store.SubjectKind.USR
                        && user.subjectKind()!=ai.neargo.auth.store.SubjectKind.MCH)))
            throw BizException.of(ErrorCode.FORBIDDEN);
        String token =
                SecurityUtils.currentToken()
                        .orElseThrow(() -> BizException.of(ErrorCode.FORBIDDEN));
        try {
            String fingerprint =
                    HexFormat.of()
                            .formatHex(
                                    MessageDigest.getInstance("SHA-256")
                                            .digest(token.getBytes(StandardCharsets.UTF_8)));
            return new ActorContext(
                    user.tenantNo(), operator ? SubjectKind.OPERATOR : SubjectKind.ACCOUNT, user.userNo(), fingerprint);
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    public ActorContext lockCreator(String expectedUserNo) {
        var actor = authenticated();
        if (actor.subjectKind()==SubjectKind.OPERATOR) {
            if (expectedUserNo==null) throw BizException.of(ErrorCode.FORBIDDEN);
            JdbcWriteGuard.require(ds,actor.tenantNo());
            var staff=jdbc.queryForList("SELECT staff_no FROM ops_staff WHERE tenant_no=? AND staff_no=? AND status='ACTIVE' AND deleted=0 FOR SHARE",
                    String.class,actor.tenantNo(),actor.principalNo());
            // 老板是商家全局登录人（TDD-商家端独立登录与员工帐号），不查会员表
            var owner=jdbc.queryForList("SELECT login_no FROM mch_login WHERE tenant_no=? AND login_no=? AND scope_entity_no IS NULL AND status='ACTIVE' AND deleted=0 FOR UPDATE",
                    String.class,actor.tenantNo(),expectedUserNo);
            if (staff.size()!=1 || owner.size()!=1) throw BizException.of(ErrorCode.FORBIDDEN);
            return actor;
        }
        boolean userAccount =
                SecurityUtils.requireUser().subjectKind() == ai.neargo.auth.store.SubjectKind.USR;
        if (expectedUserNo != null && (!userAccount || !expectedUserNo.equals(actor.principalNo())))
            throw BizException.of(ErrorCode.FORBIDDEN);
        JdbcWriteGuard.require(ds, actor.tenantNo());
        var rows =
                jdbc.queryForList(
                        userAccount
                                ? "SELECT login_no FROM mch_login WHERE tenant_no=? AND login_no=?"
                                        + " AND scope_entity_no IS NULL AND status='ACTIVE' AND deleted=0 FOR UPDATE"
                                : "SELECT mch_account_no FROM mch_account WHERE tenant_no=? AND"
                                        + " mch_account_no=? AND status='ACTIVE' AND is_owner=1 AND"
                                        + " deleted=0 FOR UPDATE",
                        String.class,
                        actor.tenantNo(),
                        actor.principalNo());
        if (rows.size() != 1) throw BizException.of(ErrorCode.FORBIDDEN);
        return actor;
    }

    public java.util.Optional<String> reserveBranch(
            ActorContext actor,
            String entity,
            ai.neargo.shop.merchant.service.StoreAdminService.CreateCommand command,
            String proposedStore) {
        JdbcWriteGuard.require(ds, actor.tenantNo());
        if (!authenticated().equals(actor)) throw BizException.of(ErrorCode.FORBIDDEN);
        var owner =
                jdbc.queryForList(
                        """
SELECT m.entity_no FROM mch_entity m JOIN mch_account a ON a.tenant_no=m.tenant_no AND a.entity_no=m.entity_no
WHERE m.tenant_no=? AND m.entity_no=? AND m.deleted=0 AND %s=? AND a.is_owner=1 AND a.status='ACTIVE' AND a.deleted=0 FOR UPDATE
"""
                                .formatted(ownerKey()),
                        String.class,
                        actor.tenantNo(),
                        entity,
                        actor.principalNo());
        if (owner.size() != 1) throw BizException.of(ErrorCode.FORBIDDEN);
        String key =
                ai.neargo.commerce.core.spi.FactDigest.of(
                        java.util.List.of(
                                SecurityUtils.requireUser().subjectKind().name(),
                                actor.principalNo(),
                                entity,
                                command.operationNo()));
        var fields = new java.util.ArrayList<String>();
        java.util.Collections.addAll(
                fields, command.name(), command.address(), command.businessTypeCode());
        fields.add(
                command.categoryNos() == null
                        ? null
                        : Integer.toString(command.categoryNos().size()));
        if (command.categoryNos() != null) fields.addAll(command.categoryNos());
        String hash = ai.neargo.commerce.core.spi.FactDigest.of(fields);
        var now = java.time.LocalDateTime.now(java.time.ZoneOffset.UTC);
        try {
            jdbc.update("""
                    INSERT INTO commerce_event_inbox(tenant_no,created_at,updated_at,version,deleted,source_system,
                      event_id,event_type,aggregate_no,payload_hash,status,received_at)
                    VALUES (?,?,?,0,0,'STORE_CREATION',?,'CREATE_BRANCH',?,?,'RECEIVED',?)
                    """, actor.tenantNo(), now, now, key, proposedStore, hash, System.currentTimeMillis());
            return java.util.Optional.empty();
        } catch (org.springframework.dao.DuplicateKeyException replay) {
            return java.util.Optional.of(jdbc.queryForList("""
                    SELECT aggregate_no FROM commerce_event_inbox WHERE tenant_no=? AND source_system='STORE_CREATION'
                      AND event_id=? AND event_type='CREATE_BRANCH' AND payload_hash=? FOR UPDATE
                    """, String.class, actor.tenantNo(), key, hash).stream().findFirst()
                    .orElseThrow(() -> BizException.of(ErrorCode.CONFLICT)));
        }
    }

    private String ownerKey() {
        return SecurityUtils.requireUser().subjectKind() == ai.neargo.auth.store.SubjectKind.USR
                ? "a.login_no"
                : "a.mch_account_no";
    }
}
