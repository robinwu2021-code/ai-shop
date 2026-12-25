package ai.neargo.shop.merchant.service.impl;

import ai.neargo.shop.common.config.ModuleDataSources;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.common.config.PlatformWritePrerequisites;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.merchant.dto.AssignPersonnelReq;
import ai.neargo.shop.merchant.dto.ChangePersonnelStatusReq;
import ai.neargo.shop.merchant.dto.CreatePersonnelReq;
import ai.neargo.shop.merchant.dto.LinkPersonnelAccountReq;
import ai.neargo.shop.merchant.dto.PersonnelAccountLinkVO;
import ai.neargo.shop.merchant.dto.PersonnelAssignmentVO;
import ai.neargo.shop.merchant.dto.PersonnelChangeVO;
import ai.neargo.shop.merchant.dto.PersonnelQuery;
import ai.neargo.shop.merchant.dto.PersonnelVO;
import ai.neargo.shop.merchant.dto.ResourceCommandScopeRow;
import ai.neargo.shop.merchant.entity.MchPersonnel;
import ai.neargo.shop.merchant.entity.MchAccount;
import ai.neargo.shop.merchant.entity.MchPersonnelPosition;
import ai.neargo.shop.merchant.entity.MchPersonnelStore;
import ai.neargo.shop.merchant.mapper.MerchantMappers;
import ai.neargo.shop.merchant.service.MerchantStaffService;
import ai.neargo.shop.merchant.service.PersonnelService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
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

/**
 * 人员、任职、岗位与账号关联。技能、STAFF 资源与占用归行业（美业在行业库），平台不读不写预约表
 * （TDD-美业预约收口行业库 §2.7 G5）。
 */
@Service
public class PersonnelServiceImpl implements PersonnelService {
    /** 拒绝原因（错误响应的 {@code data.reason}），码本身不变（TDD-店主兼任技师绑定 §2）。 */
    public static final String ACCOUNT_NOT_FOUND = "ACCOUNT_NOT_FOUND";
    public static final String ACCOUNT_DISABLED = "ACCOUNT_DISABLED";
    public static final String ACCOUNT_LINKED_ELSEWHERE = "ACCOUNT_LINKED_ELSEWHERE";
    public static final String PERSONNEL_SUSPENDED = "PERSONNEL_SUSPENDED";
    public static final String PERSONNEL_LEFT = "PERSONNEL_LEFT";
    public static final String REVISION_CHANGED = "REVISION_CHANGED";

    private final MerchantMappers.PersonnelMapper people;
    private final MerchantMappers.PersonnelStoreMapper assignments;
    private final MerchantMappers.PersonnelPositionMapper positions;
    private final MerchantMappers.MchStoreMapper stores;
    private final MerchantMappers.MchAccountMapper accounts;
    private final StaffAuditLogger audit;
    private final MerchantStaffService staff;
    private final RequestIdempotencyPort idempotency;
    private final DataSource source;
    private final PlatformWritePrerequisites writePrerequisites;
    private final ObjectMapper json;
    private final TransactionTemplate writes;
    private final TransactionTemplate reads;

    public PersonnelServiceImpl(MerchantMappers.PersonnelMapper people,
            MerchantMappers.PersonnelStoreMapper assignments, MerchantMappers.PersonnelPositionMapper positions,
            MerchantMappers.MchStoreMapper stores,
            MerchantMappers.MchAccountMapper accounts, StaffAuditLogger audit,
            MerchantStaffService staff, RequestIdempotencyPort idempotency,
            @Qualifier(ModuleDataSources.PLATFORM_DATA_SOURCE) DataSource source, ObjectMapper json,
            @Qualifier(ModuleDataSources.PLATFORM_TX_MANAGER) PlatformTransactionManager manager,
            ObjectProvider<PlatformWritePrerequisites> writePrerequisites) {
        this.people = people;
        this.assignments = assignments;
        this.positions = positions;
        this.stores = stores;
        this.accounts = accounts;
        this.audit = audit;
        this.staff = staff;
        this.idempotency = idempotency;
        this.source = source;
        this.writePrerequisites = writePrerequisites.getIfAvailable(PlatformWritePrerequisites::new);
        this.json = json;
        writes = new TransactionTemplate(manager);
        writes.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        reads = new TransactionTemplate(manager);
        reads.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        reads.setReadOnly(true);
    }

    @Override
    public PageData<PersonnelVO> listPersonnel(String entity, String store, String actor, PersonnelQuery query) {
        identity(entity, store, actor);
        if (query.storeNo() != null && !store.equals(query.storeNo())) { throw BizException.of(ErrorCode.FORBIDDEN); }
        return DataScopeContext.executeWithoutScope(() -> reads.execute(status -> {
            scope(entity, store);
            var filter = Wrappers.<MchPersonnel>lambdaQuery().eq(MchPersonnel::getTenantNo, "MAIN")
                    .eq(MchPersonnel::getEntityNo, entity).eq(query.status() != null,
                            MchPersonnel::getStatus, query.status())
                    .like(query.keyword() != null, MchPersonnel::getName, query.keyword())
                    .exists("SELECT 1 FROM mch_personnel_store a WHERE a.tenant_no=mch_personnel.tenant_no "
                            + "AND a.entity_no=mch_personnel.entity_no AND a.personnel_no=mch_personnel.personnel_no "
                            + "AND a.deleted=0 AND a.store_no={0}", store)
                    .orderByDesc(MchPersonnel::getId);
            var page = people.selectPage(new Page<>(query.page(), query.size()), filter);
            var linked = linkedAccounts(entity, page.getRecords());
            return PageData.of(page.getRecords().stream()
                            .map(person -> view(person, store, linked.get(person.getMchAccountNo()))).toList(),
                    page.getTotal(), query.page(), query.size());
        }));
    }

    @Override
    public PersonnelVO createPersonnel(String entity, String store, String actor, CreatePersonnelReq request,
            String key) {
        identity(entity, store, actor);
        return command(entity, store, actor, "CREATE", request, key, PersonnelVO.class, trusted -> {
            var person = new MchPersonnel();
            person.setTenantNo("MAIN");
            person.setEntityNo(entity);
            person.setPersonnelNo(BizKey.next("MPN"));
            person.setName(request.displayName());
            person.setAvatarRef(request.avatarRef());
            person.setStatus(MchPersonnel.ACTIVE);
            person.setVersion(1L);
            people.insert(person);
            employment(person, store, actor, request.assignment());
            evidence(person, store, actor, "PERSONNEL_CREATED", key);
            return view(person, store, null);
        });
    }

    @Override
    public PersonnelAssignmentVO assignPersonnel(String entity, String store, String actor, String personnelNo,
            AssignPersonnelReq request, String key) {
        identity(entity, store, actor);
        return command(entity, store, actor, "ASSIGN:" + personnelNo, request, key,
                PersonnelAssignmentVO.class, trusted -> {
                    var person = lock(trusted, personnelNo, request.expectedRevision());
                    requireActive(person);
                    String assignment = employment(person, store, actor, request);
                    advance(person, actor, person.getStatus());
                    evidence(person, store, actor, "PERSONNEL_ASSIGNED", key);
                    return new PersonnelAssignmentVO(personnelNo, person.getVersion(), assignment);
                });
    }

    @Override
    public PersonnelAccountLinkVO linkPersonnelAccount(String entity, String store, String actor, String personnelNo,
            LinkPersonnelAccountReq request, String key) {
        identity(entity, store, actor);
        return command(entity, store, actor, "ACCOUNT:" + personnelNo, request, key,
                PersonnelAccountLinkVO.class, trusted -> {
                    var person = lock(trusted, personnelNo, request.expectedRevision());
                    if (request.accountNo() != null) {
                        // 解绑不要求在职：离职人员占着的账号要能腾出来，店主只有这一个账号
                        requireActive(person);
                        // 店主可以绑到本人那条记录；只写人员行，不动账号的权限与登录
                        if (!MchAccount.ACTIVE.equals(lockAccount(entity, request.accountNo()).getStatus())) {
                            throw refused(ErrorCode.BAD_REQUEST, ACCOUNT_DISABLED);
                        }
                        requireUnlinked(entity, request.accountNo(), personnelNo);
                    }
                    String previousAccount = person.getMchAccountNo();
                    java.time.LocalDateTime linkedAt = request.accountNo() == null ? null : UtcTime.now();
                    one(people.linkAccount(entity, personnelNo, person.getVersion(), request.accountNo(), linkedAt,
                            actor, UtcTime.now()));
                    person.setVersion(person.getVersion() + 1);
                    person.setMchAccountNo(request.accountNo());
                    person.setAccountLinkedAt(linkedAt);
                    var change = new LinkedHashMap<String, Object>();
                    change.put("previousAccountNo", previousAccount);
                    change.put("accountNo", request.accountNo());
                    evidence(person, store, actor, "PERSONNEL_ACCOUNT_LINKED", key, change);
                    return new PersonnelAccountLinkVO(personnelNo, person.getVersion(), request.accountNo());
                });
    }

    @Override
    public PersonnelChangeVO changePersonnelStatus(String entity, String store, String actor, String personnelNo,
            ChangePersonnelStatusReq request, String key) {
        identity(entity, store, actor);
        return command(entity, store, actor, "STATUS:" + personnelNo, request, key,
                PersonnelChangeVO.class, trusted -> {
            var person = lock(trusted, personnelNo, request.expectedRevision());
            if (MchPersonnel.LEFT.equals(person.getStatus()) || person.getStatus().equals(request.status())) {
                throw BizException.of(ErrorCode.BAD_REQUEST);
            }
            // 账号关联在人员行上（Q4）
            String effect = PersonnelChangeVO.ACCOUNT_NONE;
            if (!MchPersonnel.ACTIVE.equals(request.status()) && person.getMchAccountNo() != null) {
                var account = lockAccount(entity, person.getMchAccountNo());
                if (Boolean.TRUE.equals(account.getIsOwner())) {
                    // 店主只是不再当技师，店还是他的：账号不停
                    effect = PersonnelChangeVO.OWNER_ACCOUNT_KEPT;
                } else {
                    staff.setStatus(entity, account.getMchAccountNo(), false);
                    if (!MchAccount.DISABLED.equals(lockAccount(entity, account.getMchAccountNo()).getStatus())) {
                        throw BizException.of(ErrorCode.CONFLICT);
                    }
                    effect = PersonnelChangeVO.ACCOUNT_DISABLED;
                }
            }
            advance(person, actor, request.status());
            String reasonRef = statusReason(person, store, actor, request.reason());
            evidence(person, store, actor, "PERSONNEL_STATUS_CHANGED", key,
                    Map.of("reasonRef", reasonRef, "accountEffect", effect));
            return new PersonnelChangeVO(personnelNo, person.getVersion(), person.getStatus(),
                    PersonnelChangeVO.ACCOUNT_DISABLED.equals(effect), effect);
        });
    }

    private String employment(MchPersonnel person, String store, String actor, AssignPersonnelReq request) {
        if (!store.equals(request.storeNo())) { throw BizException.of(ErrorCode.FORBIDDEN); }
        MchPersonnelStore old = null;
        if (request.assignmentNo() != null) {
            old = assignments.selectOne(Wrappers.<MchPersonnelStore>lambdaQuery()
                    .eq(MchPersonnelStore::getTenantNo, "MAIN").eq(MchPersonnelStore::getEntityNo, person.getEntityNo())
                    .eq(MchPersonnelStore::getPersonnelNo, person.getPersonnelNo())
                    .eq(MchPersonnelStore::getStoreNo, store)
                    .eq(MchPersonnelStore::getAssignmentNo, request.assignmentNo())
                    .eq(MchPersonnelStore::getStatus, "ACTIVE"));
            if (old == null || !request.assignmentNo().equals(old.getAssignmentNo())) {
                throw BizException.of(ErrorCode.NOT_FOUND);
            }
        }
        var overlap = Wrappers.<MchPersonnelStore>lambdaQuery().eq(MchPersonnelStore::getTenantNo, "MAIN")
                .eq(MchPersonnelStore::getEntityNo, person.getEntityNo())
                .eq(MchPersonnelStore::getPersonnelNo, person.getPersonnelNo()).eq(MchPersonnelStore::getStoreNo, store)
                .eq(MchPersonnelStore::getStatus, "ACTIVE")
                .ne(old != null, MchPersonnelStore::getAssignmentNo, request.assignmentNo())
                .lt(request.validTo() != null, MchPersonnelStore::getValidFrom, local(request.validTo()))
                .and(q -> q.isNull(MchPersonnelStore::getValidTo)
                        .or().gt(MchPersonnelStore::getValidTo, local(request.validFrom())));
        if (assignments.selectCount(overlap) > 0) { throw BizException.of(ErrorCode.CONFLICT); }
        if (old != null) {
            old.setStatus("INACTIVE");
            one(assignments.updateById(old));
        }
        var assignment = new MchPersonnelStore();
        assignment.setTenantNo("MAIN");
        assignment.setEntityNo(person.getEntityNo());
        assignment.setPersonnelNo(person.getPersonnelNo());
        assignment.setAssignmentNo(BizKey.next("MPA"));
        assignment.setStoreNo(store);
        assignment.setValidFrom(local(request.validFrom()));
        assignment.setValidTo(local(request.validTo()));
        assignment.setPublicVisible(request.publicVisible());
        assignment.setLevelCode(request.levelCode());
        assignment.setSortOrder(request.sortOrder());
        assignment.setStatus("ACTIVE");
        assignments.insert(assignment);
        for (String code : request.positions()) {
            var position = new MchPersonnelPosition();
            position.setTenantNo("MAIN");
            position.setEntityNo(person.getEntityNo());
            position.setPositionNo(BizKey.next("MPP"));
            position.setAssignmentNo(assignment.getAssignmentNo());
            position.setPositionCode(code);
            position.setStatus("ACTIVE");
            positions.insert(position);
        }
        requireDirectoryBounds(person, store);
        return assignment.getAssignmentNo();
    }

    private <T> T command(String entity, String store, String actor, String operation, Object request,
            String key, Class<T> type, Function<ResourceCommandScopeRow, T> action) {
        String replayKey = IdempotencyScope.requireKey(key);
        String endpoint = IdempotencyScope.endpoint("PERSONNEL", operation, entity, store);
        String hash = IdempotencyScope.requestHash(json.writeValueAsString(request));
        try {
            return DataScopeContext.executeWithoutScope(() -> writes.execute(status -> {
                var trusted = scope(entity, store);
                writePrerequisites.require(source);
                return idempotency.execute(replayKey, endpoint, actor, hash, type, () -> action.apply(trusted));
            }));
        } catch (DuplicateKeyException | ConcurrencyFailureException conflict) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }
    private ResourceCommandScopeRow scope(String entity, String store) {
        var scope = stores.lockActiveScope("MAIN", entity, store);
        if (scope == null || !entity.equals(scope.entityNo()) || !store.equals(scope.storeNo())) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return scope;
    }
    private MchPersonnel lock(ResourceCommandScopeRow scope, String personnelNo, long expected) {
        var person = people.lockScopedPersonnel(scope, personnelNo);
        if (person == null || !personnelNo.equals(person.getPersonnelNo())) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        if (person.getVersion() != expected) { throw refused(ErrorCode.CONFLICT, REVISION_CHANGED); }
        return person;
    }
    private void advance(MchPersonnel person, String actor, String status) {
        one(people.advanceMaintenance(person.getEntityNo(), person.getPersonnelNo(), person.getVersion(), status,
                actor, UtcTime.now()));
        person.setVersion(person.getVersion() + 1);
        person.setStatus(status);
    }
    private String statusReason(MchPersonnel person, String store, String actor, String reason) {
        return audit.evidence(person.getEntityNo(), store, actor, "PERSONNEL_STATUS_REASON", reason);
    }
    private void evidence(MchPersonnel person, String store, String actor, String action, String key) {
        evidence(person, store, actor, action, key, Map.of());
    }
    private void evidence(MchPersonnel person, String store, String actor, String action, String key,
            Map<String, Object> extra) {
        String ref = IdempotencyScope.requestHash(key);
        var detail = new LinkedHashMap<String, Object>();
        detail.put("personnelNo", person.getPersonnelNo());
        detail.put("status", person.getStatus());
        detail.put("revision", person.getVersion());
        detail.put("requestRef", ref);
        detail.putAll(extra);
        audit.evidence(person.getEntityNo(), store, actor, action, json.writeValueAsString(detail));
    }
    /** 账号号 → 列表上显示的账号。 */
    private Map<String, PersonnelVO.Account> linkedAccounts(String entity, List<MchPersonnel> page) {
        var numbers = page.stream().map(MchPersonnel::getMchAccountNo).filter(Objects::nonNull).toList();
        var linked = new HashMap<String, PersonnelVO.Account>();
        if (numbers.isEmpty()) { return linked; }
        accounts.selectList(Wrappers.<MchAccount>lambdaQuery().eq(MchAccount::getEntityNo, entity)
                .in(MchAccount::getMchAccountNo, numbers)).forEach(a -> linked.put(a.getMchAccountNo(),
                        new PersonnelVO.Account(a.getMchAccountNo(), a.getDisplayName(), a.getEmployeeCode(),
                                Boolean.TRUE.equals(a.getIsOwner()), a.getStatus())));
        return linked;
    }
    private PersonnelVO view(MchPersonnel person, String store, PersonnelVO.Account account) {
        var rows = assignments.selectList(Wrappers.<MchPersonnelStore>lambdaQuery()
                .eq(MchPersonnelStore::getTenantNo, "MAIN").eq(MchPersonnelStore::getEntityNo, person.getEntityNo())
                .eq(MchPersonnelStore::getPersonnelNo, person.getPersonnelNo()).eq(MchPersonnelStore::getStoreNo, store)
                .eq(MchPersonnelStore::getStatus, "ACTIVE")
                .and(q -> q.isNull(MchPersonnelStore::getValidTo).or().gt(MchPersonnelStore::getValidTo, UtcTime.now()))
                .orderByAsc(MchPersonnelStore::getValidFrom).last("LIMIT 201"));
        if (rows.size() > 200) { throw BizException.of(ErrorCode.CONFLICT); }
        return new PersonnelVO(person.getPersonnelNo(), person.getName(), person.getAvatarRef(), person.getStatus(),
                person.getVersion(), rows.stream().map(assignment -> {
                    var roles = positions.selectList(Wrappers.<MchPersonnelPosition>lambdaQuery()
                            .eq(MchPersonnelPosition::getTenantNo, "MAIN")
                            .eq(MchPersonnelPosition::getEntityNo, person.getEntityNo())
                            .eq(MchPersonnelPosition::getAssignmentNo, assignment.getAssignmentNo())
                            .eq(MchPersonnelPosition::getStatus, "ACTIVE")
                            .orderByAsc(MchPersonnelPosition::getPositionCode));
                    return new PersonnelVO.Assignment(assignment.getAssignmentNo(), store,
                            offset(assignment.getValidFrom()), offset(assignment.getValidTo()),
                            assignment.getPublicVisible(), assignment.getLevelCode(), assignment.getSortOrder(),
                            assignment.getStatus(), roles.stream().map(MchPersonnelPosition::getPositionCode).toList());
                }).toList(), account);
    }
    private MchAccount lockAccount(String entity, String accountNo) {
        var account = accounts.lockPersonnelAccount(entity, accountNo);
        if (account == null || !accountNo.equals(account.getMchAccountNo())) {
            throw refused(ErrorCode.NOT_FOUND, ACCOUNT_NOT_FOUND);
        }
        return account;
    }
    /** 一个账号只关联一个人员（库里没有唯一键）；账号行已锁住，同一账号的绑定在这里排队。 */
    private void requireUnlinked(String entity, String accountNo, String personnelNo) {
        var other = people.lockAccountLinkedElsewhere(entity, accountNo, personnelNo);
        if (!other.isEmpty()) {
            throw new BizDetailedException(ErrorCode.CONFLICT, Map.of("reason", ACCOUNT_LINKED_ELSEWHERE,
                    "linkedPersonnelNo", other.getFirst().getPersonnelNo(),
                    "linkedPersonnelName", other.getFirst().getName()));
        }
    }
    private static BizException refused(ErrorCode code, String reason) {
        return new BizDetailedException(code, Map.of("reason", reason));
    }
    /** A successful write must never leave more live children than the directory can represent. */
    private void requireDirectoryBounds(MchPersonnel person, String store) {
        long assignmentCount = assignments.selectCount(Wrappers.<MchPersonnelStore>lambdaQuery()
                .eq(MchPersonnelStore::getTenantNo, "MAIN").eq(MchPersonnelStore::getEntityNo, person.getEntityNo())
                .eq(MchPersonnelStore::getPersonnelNo, person.getPersonnelNo()).eq(MchPersonnelStore::getStoreNo, store)
                .eq(MchPersonnelStore::getStatus, "ACTIVE")
                .and(q -> q.isNull(MchPersonnelStore::getValidTo).or()
                        .gt(MchPersonnelStore::getValidTo, UtcTime.now())));
        if (assignmentCount > 200) { throw BizException.of(ErrorCode.CONFLICT); }
    }
    /** 主体、门店、操作人取自服务端上下文而非入参，这里守的是直接调本服务的路径；人员号与请求体由控制器入参校验 */
    private void identity(String entity, String store, String actor) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Personnel owner queries must start outside a caller transaction");
        }
        reference(entity);
        reference(store);
        if (actor == null || actor.isBlank() || actor.length() > 64) { throw BizException.of(ErrorCode.BAD_REQUEST); }
    }
    private void reference(String value) {
        if (value == null || value.isBlank() || value.length() > 32 || !value.equals(value.trim())) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
    }
    private void requireActive(MchPersonnel person) {
        if (!MchPersonnel.ACTIVE.equals(person.getStatus())) {
            throw refused(ErrorCode.CONFLICT,
                    MchPersonnel.LEFT.equals(person.getStatus()) ? PERSONNEL_LEFT : PERSONNEL_SUSPENDED);
        }
    }
    private void one(int rows) { if (rows != 1) { throw BizException.of(ErrorCode.CONFLICT); } }
    private LocalDateTime local(OffsetDateTime at) { return at == null ? null : at.toLocalDateTime(); }
    private OffsetDateTime offset(LocalDateTime at) { return at == null ? null : at.atOffset(ZoneOffset.UTC); }
}
