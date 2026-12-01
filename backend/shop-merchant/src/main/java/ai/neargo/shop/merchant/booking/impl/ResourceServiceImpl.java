package ai.neargo.shop.merchant.booking.impl;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.merchant.booking.policy.ResourceOccupationGuard;
import ai.neargo.shop.merchant.dto.ResourceCommandScopeRow;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.merchant.booking.mapper.BookingReadTables;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.common.config.PlatformWritePrerequisites;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.merchant.dto.ResourceQuery;
import ai.neargo.shop.merchant.dto.ResourceVO;
import ai.neargo.shop.merchant.dto.SaveResourceReq;
import ai.neargo.shop.merchant.booking.entity.MchResource;
import ai.neargo.shop.merchant.mapper.MerchantMappers;
import ai.neargo.shop.merchant.service.ResourceService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Physical maintenance shares admission's resource root; canonical STAFF remains owned by personnel maintenance. */
@Service
public class ResourceServiceImpl implements ResourceService {
    private final ResourceOccupationGuard occupations;
    private final ai.neargo.shop.merchant.booking.mapper.BookingMappers.ResourceMapper resources;
    private final MerchantMappers.PersonnelMapper people;
    private final MerchantMappers.MchStoreMapper stores;
    private final ai.neargo.shop.merchant.service.impl.StaffAuditLogger audit;
    private final RequestIdempotencyPort idempotency;
    private final ObjectMapper json;
    private final DataSource source;
    private final PlatformWritePrerequisites writePrerequisites;
    private final TransactionTemplate writes;
    private final TransactionTemplate reads;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private RsvResourceCreateStore rsvCreate;
    @org.springframework.beans.factory.annotation.Autowired
    @Qualifier("dataSource")
    private DataSource primary;

    public ResourceServiceImpl(ResourceOccupationGuard occupations, ai.neargo.shop.merchant.booking.mapper.BookingMappers.ResourceMapper resources, MerchantMappers.PersonnelMapper people,
            MerchantMappers.MchStoreMapper stores, ai.neargo.shop.merchant.service.impl.StaffAuditLogger audit,
            RequestIdempotencyPort idempotency, ObjectMapper json, @Qualifier(ModuleDataSources.TRADE_DATA_SOURCE) DataSource source,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager,
            ObjectProvider<PlatformWritePrerequisites> writePrerequisites) {
        this.occupations = occupations;
        this.resources = resources;
        this.people = people;
        this.stores = stores;
        this.audit = audit;
        this.idempotency = idempotency;
        this.json = json;
        this.source = source;
        this.writePrerequisites = writePrerequisites.getIfAvailable(PlatformWritePrerequisites::new);
        writes = new TransactionTemplate(manager);
        writes.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        reads = new TransactionTemplate(manager);
        reads.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        reads.setReadOnly(true);
    }

    @Override
    public PageData<ResourceVO> listResources(String entity, String store, String actor, ResourceQuery query) {
        identity(entity, store, actor);
        if (query == null) { throw BizException.of(ErrorCode.BAD_REQUEST); }
        requireStore(store, query.storeNo());
        return DataScopeContext.executeWithoutScope(() -> reads.execute(status -> BookingReadTables.read(() -> {
            scope(entity, store);
            var filter = Wrappers.<MchResource>lambdaQuery().eq(MchResource::getTenantNo, "MAIN")
                    .eq(MchResource::getEntityNo, entity)
                    .eq(query.type() != null, MchResource::getResourceType, query.type())
                    .eq(query.status() != null, MchResource::getStatus, query.status())
                    .like(query.keyword() != null, MchResource::getName, query.keyword())
                    .and(q -> q.eq(MchResource::getStoreNo, store)
                        .in(MchResource::getResourceType, Set.of("ROOM", "SEAT", "DEVICE"))
                        .or(staff -> staff.eq(MchResource::getResourceType, "STAFF")
                            .exists("SELECT 1 FROM mch_personnel_store a JOIN mch_personnel p "
                                + "ON p.tenant_no=a.tenant_no AND p.entity_no=a.entity_no "
                                + "AND p.personnel_no=a.personnel_no AND p.deleted=0 "
                                + "WHERE a.tenant_no=mch_resource.tenant_no AND a.entity_no=mch_resource.entity_no "
                                + "AND a.personnel_no=mch_resource.personnel_no AND a.store_no={0} "
                                + "AND a.deleted=0 AND a.status='ACTIVE' "
                                + "AND (a.valid_to IS NULL OR a.valid_to>{1})", store, now())))
                    .orderByDesc(MchResource::getId);
            var page = resources.selectPage(new Page<>(query.page(), query.size()), filter);
            return PageData.of(page.getRecords().stream().map(this::view).toList(), page.getTotal(),
                    query.page(), query.size());
        })));
    }

    @Override
    public ResourceVO saveResource(String entity, String store, String actor, SaveResourceReq request, String key) {
        identity(entity, store, actor);
        if (request == null) { throw BizException.of(ErrorCode.BAD_REQUEST); }
        requireStore(store, request.storeNo());
        String replayKey = IdempotencyScope.requireKey(key);
        String endpoint = IdempotencyScope.endpoint("RESOURCE", "SAVE", entity, store);
        String hash = IdempotencyScope.requestHash(json.writeValueAsString(request));
        try {
            if (rsvCreate != null) {
                return DataScopeContext.executeWithoutScope(() -> rsvCreate.write(() -> {
                    scope(entity, store);
                    writePrerequisites.require(primary);
                    return idempotency.execute(replayKey, endpoint, actor, hash, ResourceVO.class, () -> {
                        MchResource row;
                        if (request.resourceNo() == null) {
                            row = newResource(entity, store, actor, request);
                            one(rsvCreate.insert(row));
                        } else {
                            row = rsvCreate.lockPhysical(entity, store, request.resourceNo());
                            requireEditable(store, request, row);
                            rsvCreate.requireNoWork(row, !row.getCapacity().equals(request.capacity()));
                            one(rsvCreate.updatePhysical(row, request.expectedRevision(), request.name(),
                                    request.capacity(), request.status(), actor));
                            applyMaintenance(row, request);
                        }
                        evidence(row, actor, replayKey);
                        return view(row);
                    });
                }));
            }
            return DataScopeContext.executeWithoutScope(() -> writes.execute(status -> {
                scope(entity, store);
                writePrerequisites.require(source);
                return idempotency.execute(replayKey, endpoint, actor, hash, ResourceVO.class, () -> {
                    MchResource row;
                    if (request.resourceNo() == null) {
                        row = newResource(entity, store, actor, request);
                        one(resources.insert(row));
                    } else {
                        var trusted = stores.selectActiveScope("MAIN", entity, store);
                        row = resources.lockScopedResource(trusted, request.resourceNo());
                        requireEditable(store, request, row);
                        fence(trusted, row, request);
                        one(resources.saveMaintenance(entity, store, row.getResourceNo(), request.expectedRevision(),
                                request.name(), request.capacity(), request.status(), actor, now()));
                        applyMaintenance(row, request);
                    }
                    evidence(row, actor, key);
                    return view(row);
                });
            }));
        } catch (DuplicateKeyException | ConcurrencyFailureException conflict) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    private void requireEditable(String store, SaveResourceReq request, MchResource row) {
        if (row == null || !request.resourceNo().equals(row.getResourceNo())) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        if (!Set.of("ROOM", "SEAT", "DEVICE").contains(row.getResourceType())
                || !request.type().equals(row.getResourceType()) || row.getPersonnelNo() != null
                || !store.equals(row.getStoreNo())) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        if (row.getVersion().longValue() != request.expectedRevision()) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    private void applyMaintenance(MchResource row, SaveResourceReq request) {
        row.setName(request.name());
        row.setCapacity(request.capacity());
        row.setStatus(request.status());
        row.setVersion(row.getVersion() + 1);
    }

    private MchResource newResource(String entity, String store, String actor, SaveResourceReq request) {
        var row = new MchResource();
        row.setTenantNo("MAIN");
        row.setEntityNo(entity);
        row.setResourceNo(BizKey.next("MRS"));
        row.setStoreNo(store);
        row.setResourceType(request.type());
        row.setName(request.name());
        row.setCapacity(request.capacity());
        row.setStatus(request.status());
        row.setVersion(1L);
        row.setCreatedBy(actor);
        row.setUpdatedBy(actor);
        return row;
    }

    private void fence(ResourceCommandScopeRow scope, MchResource row, SaveResourceReq request) {
        String entity = scope.entityNo();
        occupations.requireNoWork(scope, row.getResourceNo());
        if (row.getOpenOccupationNo() != null || people.countPendingMaintenance(entity) > 0
                || people.countResourceWork(entity, row.getResourceNo()) > 0
                || !row.getCapacity().equals(request.capacity())
                    && resources.countMaintenanceBuckets(entity, row.getResourceNo()) > 0) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }
    private void evidence(MchResource row, String actor, String key) {
        String ref = IdempotencyScope.requestHash(key);
        audit.evidence(row.getEntityNo(), row.getStoreNo(), actor, "RESOURCE_SAVED", json.writeValueAsString(Map.of("resourceNo", row.getResourceNo(), "revision", row.getVersion(),
                "capacity", row.getCapacity(), "status", row.getStatus(), "requestRef", ref)));
    }
    private ResourceVO view(MchResource row) {
        return new ResourceVO(row.getResourceNo(), row.getResourceType(), row.getStoreNo(), row.getPersonnelNo(),
                row.getName(), row.getCapacity(), row.getStatus(), row.getVersion(), row.getOpenOccupationNo() != null);
    }
    private void scope(String entity, String store) {
        var trusted = stores.selectActiveScope("MAIN", entity, store);
        if (trusted == null || !entity.equals(trusted.entityNo()) || !store.equals(trusted.storeNo())) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
    }
    private void identity(String entity, String store, String actor) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Resource maintenance must start outside a caller transaction");
        }
        reference(entity, 32);
        reference(store, 32);
        reference(actor, 64);
    }
    private void reference(String value, int max) {
        if (value == null || value.isBlank() || value.length() > max || !value.equals(value.trim())) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
    }
    private void requireStore(String store, String requested) {
        if (requested != null && !store.equals(requested)) { throw BizException.of(ErrorCode.FORBIDDEN); }
    }
    private void one(int count) { if (count != 1) { throw BizException.of(ErrorCode.CONFLICT); } }
    private LocalDateTime now() { return LocalDateTime.now(ZoneOffset.UTC); }
}
