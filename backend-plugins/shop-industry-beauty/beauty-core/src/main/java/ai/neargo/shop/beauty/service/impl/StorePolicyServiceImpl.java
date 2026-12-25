package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.common.config.ModuleDataSources;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.beauty.dto.PolicyVersionVO;
import ai.neargo.shop.beauty.dto.StorePolicyQuery;
import ai.neargo.shop.beauty.dto.StorePolicyVO;
import ai.neargo.shop.beauty.dto.PublishStorePolicyVersionReq;
import ai.neargo.shop.beauty.entity.BtyStorePolicy;
import ai.neargo.shop.beauty.entity.BtyStorePolicyVersion;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.service.StorePolicyService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.idem.IdempotencyScope;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Publishes immutable facts and a head pointer together; zero-row CAS and unique-key races are conflicts.
 *
 * <p>防重不走平台库回执（TDD-美业预约收口行业库 §7 Q8）：修订行自带 {@code request_key_hash} 唯一键，
 * 与头指针同一行业库事务提交，修订行就是回执——不会出现「回执记了成功、策略没写」或失败后占位卡住重试。
 */
public class StorePolicyServiceImpl implements StorePolicyService {
    private final BeautyMappers.StorePolicyMapper policies;
    private final BeautyMappers.StorePolicyVersionMapper versions;
    private final ObjectMapper json;

    public StorePolicyServiceImpl(BeautyMappers.StorePolicyMapper policies,
            BeautyMappers.StorePolicyVersionMapper versions, ObjectMapper json) {
        this.policies = policies;
        this.versions = versions;
        this.json = json;
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.INDUSTRY_TX_MANAGER, readOnly = true)
    public StorePolicyVO getPolicy(String entityNo, String currentStoreNo, String actorNo, StorePolicyQuery query) {
        IdempotencyScope.endpoint("BEAUTY", "GET_STORE_POLICY", entityNo, currentStoreNo);
        if (actorNo == null || actorNo.isBlank() || query == null) { throw BizException.of(ErrorCode.BAD_REQUEST); }
        if (query.storeNo() != null && !currentStoreNo.equals(query.storeNo())) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        LocalDateTime at = query.at() == null ? UtcTime.now()
                : query.at().withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
        return DataScopeContext.executeWithoutScope(() -> {
            var head = policies.selectOne(BtyStorePolicy.beautyQuery()
                    .eq(BtyStorePolicy::getTenantNo, BeautyTenant.NO).eq(BtyStorePolicy::getEntityNo, entityNo)
                    .eq(BtyStorePolicy::getStoreNo, currentStoreNo).eq(BtyStorePolicy::getStatus, BtyStorePolicy.ACTIVE));
            if (head == null) { throw BizException.of(ErrorCode.NOT_FOUND); }
            var version = versions.selectOne(BtyStorePolicyVersion.beautyQuery()
                    .eq(BtyStorePolicyVersion::getTenantNo, BeautyTenant.NO).eq(BtyStorePolicyVersion::getEntityNo, entityNo)
                    .eq(BtyStorePolicyVersion::getPolicyNo, head.getPolicyNo())
                    .le(BtyStorePolicyVersion::getEffectiveAt, at)
                    .orderByDesc(BtyStorePolicyVersion::getEffectiveAt, BtyStorePolicyVersion::getRevisionIndex)
                    .last("LIMIT 1"));
            if (version == null) { throw BizException.of(ErrorCode.NOT_FOUND); }
            var rule = json.readValue(version.getCancelRule(), PublishStorePolicyVersionReq.CancellationRule.class);
            var modes = json.readValue(version.getAllowedModes(), String[].class);
            return new StorePolicyVO(head.getPolicyNo(), currentStoreNo, head.getVersion(),
                    version.getPolicyVersionNo(),
                    version.getRevisionIndex(), version.getEffectiveAt().atOffset(ZoneOffset.UTC),
                    new PublishStorePolicyVersionReq.Policy(version.getBookingAheadDays(), rule, Set.of(modes),
                            head.capabilitySet(json)));
        });
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.INDUSTRY_TX_MANAGER)
    public PolicyVersionVO publishPolicyVersion(String entityNo, String currentStoreNo, String actorNo,
            PublishStorePolicyVersionReq req, String idempotencyKey) {
        String key = IdempotencyScope.requireKey(idempotencyKey);
        if (req == null || actorNo == null || actorNo.isBlank()) { throw BizException.of(ErrorCode.BAD_REQUEST); }
        String endpoint = IdempotencyScope.endpoint("BEAUTY", "PUBLISH_STORE_POLICY", entityNo, currentStoreNo);
        var policy = req.policy();
        String snapshot = IdempotencyScope.requestHash(req.validFrom().toString(),
                policy.bookingAheadDays().toString(), policy.cancelRule().freeCancelBeforeMinutes().toString(),
                policy.cancelRule().allowCustomerCancel().toString(), String.join(",", policy.allowedModes()));
        String keyHash = IdempotencyScope.requestHash(endpoint, key);
        // 发布人进请求摘要：别人拿同一个键只得到冲突，看不到原结果
        var capabilities = policy.capabilities();
        String requestHash = capabilities == null
                ? IdempotencyScope.requestHash(actorNo, req.expectedRevision().toString(), snapshot)
                : IdempotencyScope.requestHash(actorNo, req.expectedRevision().toString(), snapshot,
                        String.join(",", capabilities));
        try {
            // Caller has verified auth/resource facts; every SQL below still includes trusted entity/store or parent.
            return DataScopeContext.executeWithoutScope(() -> {
                BtyStorePolicyVersion accepted = versions.selectOne(BtyStorePolicyVersion.beautyQuery()
                        .eq(BtyStorePolicyVersion::getTenantNo, BeautyTenant.NO)
                        .eq(BtyStorePolicyVersion::getEntityNo, entityNo)
                        .eq(BtyStorePolicyVersion::getStoreNo, currentStoreNo)
                        .eq(BtyStorePolicyVersion::getRequestKeyHash, keyHash));
                if (accepted != null) {
                    if (!requestHash.equals(accepted.getRequestHash())) { throw BizException.of(ErrorCode.CONFLICT); }
                    // 摘要含 validFrom 原文，相同即同一请求：原样组装首次结果
                    return new PolicyVersionVO(accepted.getPolicyNo(), accepted.getPolicyVersionNo(),
                            accepted.getRevisionIndex(), req.validFrom(), accepted.getSnapshotHash());
                }
                return publish(entityNo, currentStoreNo, actorNo, req, keyHash, requestHash, snapshot);
            });
        } catch (DuplicateKeyException | ConcurrencyFailureException conflict) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    private PolicyVersionVO publish(String entity, String store, String actor, PublishStorePolicyVersionReq req,
            String keyHash, String requestHash, String snapshot) {
        BtyStorePolicy head = policies.selectOne(BtyStorePolicy.beautyQuery()
                .eq(BtyStorePolicy::getTenantNo, BeautyTenant.NO).eq(BtyStorePolicy::getEntityNo, entity)
                .eq(BtyStorePolicy::getStoreNo, store));
        String versionNo = BizKey.next("BTPV");
        String capabilities = req.policy().capabilities() == null ? null
                : json.writeValueAsString(req.policy().capabilities());
        long revision;
        if (head == null) {
            if (req.expectedRevision() != 0) { throw BizException.of(ErrorCode.CONFLICT); }
            head = new BtyStorePolicy();
            head.setEntityNo(entity);
            head.setPolicyNo(BizKey.next("BTP"));
            head.setStoreNo(store);
            head.setCurrentPolicyVersionNo(versionNo);
            head.setStatus(BtyStorePolicy.ACTIVE);
            head.setVersion(1L);
            head.setCapabilities(capabilities);
            policies.insert(head); // Stable store unique key arbitrates first creation; no empty locking query.
            revision = 1;
        } else {
            head = policies.selectScopedForUpdate(entity, store, head.getPolicyNo());
            if (head == null || req.expectedRevision() == 0 || !req.expectedRevision().equals(head.getVersion())) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
            revision = Math.addExact(head.getVersion(), 1L);
        }
        BtyStorePolicyVersion version = new BtyStorePolicyVersion();
        version.setEntityNo(entity);
        version.setPolicyVersionNo(versionNo);
        version.setPolicyNo(head.getPolicyNo());
        version.setStoreNo(store);
        version.setRevisionIndex(Math.toIntExact(revision));
        version.setBookingAheadDays(req.policy().bookingAheadDays());
        version.setCancelRule(json.writeValueAsString(req.policy().cancelRule()));
        version.setAllowedModes(json.writeValueAsString(req.policy().allowedModes()));
        version.setEffectiveAt(req.validFrom().toLocalDateTime());
        version.setSchemaVersion(1);
        version.setSnapshotHash(snapshot);
        version.setRequestKeyHash(keyHash);
        version.setRequestHash(requestHash);
        version.setActorNo(actor);
        versions.insert(version);
        if (req.expectedRevision() > 0 && policies.switchCurrentVersion(entity, store, head.getPolicyNo(),
                req.expectedRevision(), versionNo, actor, UtcTime.now()) != 1) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        if (req.expectedRevision() > 0 && capabilities != null) {
            policies.updateCapabilities(entity, store, head.getPolicyNo(), capabilities);
        }
        return new PolicyVersionVO(head.getPolicyNo(), versionNo, revision, req.validFrom(), snapshot);
    }
}
