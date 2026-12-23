package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.dto.AppointmentItemReq;
import ai.neargo.shop.beauty.dto.AppointmentPlanItemVO;
import ai.neargo.shop.beauty.dto.PublishServiceDefinitionVersionReq;
import ai.neargo.shop.beauty.dto.PublishStorePolicyVersionReq;
import ai.neargo.shop.beauty.dto.WorkOrderRequirementVO;
import ai.neargo.shop.beauty.dto.WorkOrderStepTemplateVO;
import ai.neargo.shop.beauty.dto.WorkOrderTaskSnapshotVO;
import ai.neargo.shop.beauty.entity.BtyAppointment;
import ai.neargo.shop.beauty.entity.BtyAppointmentArrangement;
import ai.neargo.shop.beauty.entity.BtyAppointmentItem;
import ai.neargo.shop.beauty.entity.BtyStorePolicy;
import ai.neargo.shop.beauty.entity.BtyStorePolicyVersion;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.ReceptionIdentity.VerifiedIdentity;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.spi.product.ServiceCatalogFactsPort;
import ai.neargo.shop.beauty.booking.BeautyBooking;
import ai.neargo.shop.beauty.booking.policy.ResourcePlanContract;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 按本地定义与当前生效那一版（及其占用）重建开单范围。 */
public final class WorkOrderPreparation {
    private final ObjectProvider<ServiceCatalogFactsPort> products;
    private final AppointmentPersistence db;
    private final AppointmentCoordinator appointments;
    private final ServiceDefinitions definitions;
    private final BeautyMappers.StorePolicyMapper policies;
    private final BeautyMappers.StorePolicyVersionMapper policyVersions;
    public WorkOrderPreparation(AppointmentPersistence db, AppointmentCoordinator appointments,
            ServiceDefinitions definitions, BeautyMappers.StorePolicyMapper policies,
            BeautyMappers.StorePolicyVersionMapper policyVersions, ObjectProvider<ServiceCatalogFactsPort> products) {
        this.db = db; this.appointments = appointments; this.definitions = definitions;
        this.policies = policies; this.policyVersions = policyVersions;
        this.products = products;
    }
    public PreparedWorkOrderScope fromAppointment(BtyAppointment root) {
        var evidence = appointments.currentHold(root);
        return db.read(() -> load(root, evidence));
    }
    private PreparedWorkOrderScope load(BtyAppointment root, CurrentHold evidence) {
        var arrangement = db.arrangements.selectOne(Wrappers.<BtyAppointmentArrangement>lambdaQuery()
                .eq(BtyAppointmentArrangement::getTenantNo, root.getTenantNo())
                .eq(BtyAppointmentArrangement::getEntityNo, root.getEntityNo())
                .eq(BtyAppointmentArrangement::getAppointmentNo, root.getAppointmentNo())
                .eq(BtyAppointmentArrangement::getArrangementRevision, evidence.arrangementRevision()));
        AppointmentPersistence.require(arrangement != null && evidence.arrangementHash().equals(
                IdempotencyScope.requestHash(arrangement.getPreviewNo(), arrangement.getHoldNo(),
                        arrangement.getSnapshot())));
        var preview = db.preview(arrangement.getPreviewNo());
        var snapshot = db.json.readValue(arrangement.getSnapshot(), AppointmentMatching.Snapshot.class);
        AppointmentPersistence.require(!snapshot.items().isEmpty() && snapshot.items().size() <= 10);
        var policy = policyVersions.selectOne(BtyStorePolicyVersion.beautyQuery()
                .eq(BtyStorePolicyVersion::getTenantNo, root.getTenantNo())
                .eq(BtyStorePolicyVersion::getEntityNo, root.getEntityNo())
                .eq(BtyStorePolicyVersion::getPolicyVersionNo, root.getPolicyVersionNo()));
        AppointmentPersistence.require(policy != null && policy.getSchemaVersion() == 1);
        var head = policies.selectOne(BtyStorePolicy.beautyQuery()
                .eq(BtyStorePolicy::getTenantNo, root.getTenantNo()).eq(BtyStorePolicy::getEntityNo, root.getEntityNo())
                .eq(BtyStorePolicy::getStoreNo, root.getStoreNo()).eq(BtyStorePolicy::getPolicyNo,
                        policy.getPolicyNo()));
        AppointmentPersistence.require(head != null);
        var cancel = verifiedPolicy(policy);
        AppointmentPersistence.require(cancel.equals(snapshot.cancelRule())
                && root.getPolicyVersionNo().equals(preview.getPolicyVersionNo()));
        List<ObservedHead> heads = new ArrayList<>();
        heads.add(new ObservedHead("POLICY", head.getPolicyNo(), head.getVersion(), head.getCurrentPolicyVersionNo()));
        List<WorkOrderTaskSnapshotVO> frozen = new ArrayList<>();
        var scope = new BeautyBooking.Scope(root.getTenantNo(), root.getEntityNo(), root.getStoreNo());
        for (var item : snapshot.items()) {
            var line = db.items.selectOne(Wrappers.<BtyAppointmentItem>lambdaQuery()
                    .eq(BtyAppointmentItem::getTenantNo, root.getTenantNo())
                    .eq(BtyAppointmentItem::getEntityNo, root.getEntityNo())
                    .eq(BtyAppointmentItem::getAppointmentNo, root.getAppointmentNo())
                    .eq(BtyAppointmentItem::getAppointmentItemNo, item.appointmentItemNo()));
            AppointmentPersistence.require(line != null && line.getSkuNo().equals(item.skuNo())
                    && line.getDefinitionVersionNo().equals(item.definitionVersionNo())
                    && line.getQty().compareTo(BigDecimal.valueOf(item.qty())) == 0
                    && "COUNT".equals(line.getUom()));
            frozen.add(loadDefinition(scope, item, heads));
        }
        var plan = ResourcePlanContract.decode(preview.getFrozenPlan());
        List<ResourcePlanContract.Demand> demands = new ArrayList<>();
        List<ResourcePlanContract.Qualification> qualifications = new ArrayList<>();
        int total = 0;
        for (int i = 0; i < snapshot.items().size(); i++) {
            var item = snapshot.items().get(i); var def = frozen.get(i);
            for (var rule : def.requirements()) {
                var matches = snapshot.assignments().stream().filter(a ->
                        a.appointmentItemNo().equals(item.appointmentItemNo())
                        && a.requirementNo().equals(rule.requirementNo())).toList();
                AppointmentPersistence.require(matches.size() == rule.qty());
                for (int n = 0; n < matches.size(); n++) {
                    var a = matches.get(n); total++;
                    AppointmentPersistence.require(a.startAt().equals(item.serviceStartAt().plusMinutes(rule.offsetMin())
                            .minusMinutes(def.bufferBeforeMin())) && a.endAt().equals(item.serviceStartAt()
                            .plusMinutes(rule.offsetMin() + rule.durationMin() + def.bufferAfterMin()))
                            && ("STAFF".equals(rule.resourceType()) == (a.personnelNo() != null)));
                    String group = item.appointmentItemNo() + ":" + rule.requirementNo() + ":" + n;
                    demands.add(new ResourcePlanContract.Demand(a.resourceNo(), group, 1,
                            List.of(new ResourcePlanContract.Interval(a.startAt().toInstant(),
                                    a.endAt().toInstant()))));
                    qualifications.add(new ResourcePlanContract.Qualification(a.resourceNo(), group,
                            a.personnelNo() == null ? null : rule.skillGoodsNo(),
                            a.personnelNo() == null ? null : item.skuNo(), a.personnelNo() != null));
                }
            }
        }
        AppointmentPersistence.require(total == snapshot.assignments().size()
                && plan.equals(new ResourcePlanContract.FrozenPlan(demands, qualifications)));
        var identity = root.getCustomerRef() == null ? new VerifiedIdentity("GUEST", root.getGuestRef())
                : new VerifiedIdentity("USER", root.getCustomerRef());
        return new PreparedWorkOrderScope(identity, new FrozenAppointmentScope(snapshot.items(), frozen,
                root.getPolicyVersionNo(), cancel, heads, evidence), snapshot.assignments());
    }
    /**
     * 冻结一个预约项目的服务定义（TDD-美业域迁移新库 §2.8 P5）：按项目记下的版本号向商品域取那一版，
     * 并记下这个 SKU 现在的版本，开单时按版本号做乐观核对（{@link #verifyLocked}）。
     */
    private WorkOrderTaskSnapshotVO loadDefinition(BeautyBooking.Scope scope, AppointmentPlanItemVO item,
            List<ObservedHead> heads) {
            var version = definitions.byVersion(scope.entityNo(), scope.storeNo(), item.skuNo(),
                    item.definitionVersionNo());
            AppointmentPersistence.require(version != null && item.qty() == 1
                    && item.goodsNo().equals(version.definitionNo())
                    && version.duration().minutes() == item.durationMin()
                    && (item.serviceStartAt() == null || item.serviceEndAt().equals(
                            item.serviceStartAt().plusMinutes(item.durationMin()))));
            var current = definitions.current(scope.entityNo(), scope.storeNo(), item.skuNo());
            AppointmentPersistence.require(current != null && current.active());
            heads.add(new ObservedHead("DEFINITION", item.skuNo(), current.revision(), current.definitionVersionNo()));
            var rules = version.requirements();
            AppointmentPersistence.require(!rules.isEmpty() && rules.size() <= 30
                    && version.steps().equals(ServiceDefinitions.STEPS));
            return new WorkOrderTaskSnapshotVO(1, item.goodsNo(), item.skuNo(), item.definitionVersionNo(),
                    version.hash(), item.durationMin(), version.duration().bufferBeforeMin(),
                    version.duration().bufferAfterMin(), rules, version.steps(), version.notes());
    }
    /** 到店后加的一项冻结成任务用的服务定义；必须在事务外调用。 */
    WorkOrderTaskSnapshotVO taskSnapshot(BeautyBooking.Scope scope, AppointmentPlanItemVO item) {
        return loadDefinition(scope, item, new ArrayList<>());
    }

    /** No resource is selected: real directory facts and published local definitions freeze an unassigned scope. */
    public PreparedWorkOrderScope unassigned(String entity, String store, VerifiedIdentity identity,
            List<AppointmentItemReq> requested) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("work-order facts require no caller transaction");
        }
        var owner = products.getObject();
        var fact = owner.store(store);
        AppointmentPersistence.require(fact != null && entity.equals(fact.entityNo()) && store.equals(fact.storeNo())
                && "ACTIVE".equals(fact.status()) && fact.catalog() != null
                && entity.equals(fact.catalog().entityNo()) && store.equals(fact.catalog().storeNo()));
        List<ServiceCatalogFactsPort.Service> facts = new ArrayList<>();
        for (var input : requested) {
            var product = owner.service(store, input.skuNo());
            AppointmentPersistence.require(product != null && product.store() != null
                    && entity.equals(product.store().entityNo()) && store.equals(product.store().storeNo())
                    && "ACTIVE".equals(product.store().status()) && input.skuNo().equals(product.skuNo())
                    && product.goodsNo() != null && product.durationMin() > 0 && product.priceMinor() >= 0
                    && product.goodsRevision() != null && product.goodsRevision() >= 0
                    && product.skuRevision() != null && product.skuRevision() >= 0);
            var catalog = product.store().catalog();
            AppointmentPersistence.require(catalog != null && entity.equals(catalog.entityNo())
                    && store.equals(catalog.storeNo()));
            if (catalog.configured()) {
                var entry = catalog.definition().visibleEntry(input.skuNo());
                AppointmentPersistence.require(entry != null && entry.saleableAt(Instant.now(),
                        catalog.definition().timezone()));
            }
            facts.add(product);
        }
        var scope = new BeautyBooking.Scope(BeautyTenant.NO, entity, store);
        return db.read(() -> {
            List<AppointmentPlanItemVO> items = new ArrayList<>();
            List<WorkOrderTaskSnapshotVO> frozen = new ArrayList<>();
            List<ObservedHead> heads = new ArrayList<>();
            for (int i = 0; i < requested.size(); i++) {
                var product = facts.get(i);
                var head = definitions.current(entity, store, product.skuNo());
                AppointmentPersistence.require(head != null && head.active());
                for (int n = 0; n < requested.get(i).qty(); n++) {
                    var item = new AppointmentPlanItemVO(null, product.skuNo(), product.goodsNo(),
                            head.definitionVersionNo(), 1, product.priceMinor(), product.durationMin(),
                            null, null, product.goodsRevision(), product.skuRevision());
                    items.add(item); frozen.add(loadDefinition(scope, item, heads));
                }
            }
            AppointmentPersistence.require(!items.isEmpty() && items.size() <= 10);
            var policy = policies.selectOne(BtyStorePolicy.beautyQuery()
                    .eq(BtyStorePolicy::getTenantNo, scope.tenantNo()).eq(BtyStorePolicy::getEntityNo, entity)
                    .eq(BtyStorePolicy::getStoreNo, store));
            String policyNo = null;
            PublishStorePolicyVersionReq.CancellationRule cancel = null;
            if (policy != null) {
                AppointmentPersistence.require(BtyStorePolicy.ACTIVE.equals(policy.getStatus()));
                var version = policyVersions.selectOne(BtyStorePolicyVersion.beautyQuery()
                        .eq(BtyStorePolicyVersion::getTenantNo, scope.tenantNo())
                        .eq(BtyStorePolicyVersion::getEntityNo, entity)
                        .eq(BtyStorePolicyVersion::getPolicyNo, policy.getPolicyNo())
                        .eq(BtyStorePolicyVersion::getPolicyVersionNo, policy.getCurrentPolicyVersionNo()));
                AppointmentPersistence.require(version != null && version.getSchemaVersion() == 1
                        && !version.getEffectiveAt().isAfter(AppointmentPersistence.now()));
                policyNo = version.getPolicyVersionNo();
                cancel = verifiedPolicy(version);
                heads.add(new ObservedHead("POLICY", policy.getPolicyNo(), policy.getVersion(),
                        policy.getCurrentPolicyVersionNo()));
            }
            return new PreparedWorkOrderScope(identity, new FrozenAppointmentScope(items, frozen, policyNo, cancel,
                    heads, null), List.of(), scope);
        });
    }
    private PublishStorePolicyVersionReq.CancellationRule verifiedPolicy(BtyStorePolicyVersion policy) {
        AppointmentPersistence.require(policy.getSchemaVersion() == 1);
        var cancel = db.json.readValue(policy.getCancelRule(), PublishStorePolicyVersionReq.CancellationRule.class);
        var modes = new TreeSet<>(Arrays.asList(db.json.readValue(policy.getAllowedModes(), String[].class)));
        String hash = IdempotencyScope.requestHash(policy.getEffectiveAt().atOffset(ZoneOffset.UTC).toString(),
                policy.getBookingAheadDays().toString(), cancel.freeCancelBeforeMinutes().toString(),
                cancel.allowCustomerCancel().toString(), String.join(",", modes));
        AppointmentPersistence.require(hash.equals(policy.getSnapshotHash()));
        return cancel;
    }
    /**
     * A new CREATE cannot acquire resources under a definition or policy that is no longer selected.
     * 服务定义归商品域、不能在这个事务里加锁：按版本号做乐观核对（各 SKU 现在的版本仍是预约选中的那一版）。
     */
    public void verifyCreateLocked(AppointmentMatching.Matched match) {
        var scope = match.scope();
        var selected = new TreeMap<String, String>();
        for (var item : match.snapshot().items()) {
            var previous = selected.putIfAbsent(item.skuNo(), item.definitionVersionNo());
            AppointmentPersistence.require(previous == null || previous.equals(item.definitionVersionNo()));
        }
        for (var entry : selected.entrySet()) {
            var current = definitions.current(scope.entityNo(), scope.storeNo(), entry.getKey());
            AppointmentPersistence.require(current != null && current.active()
                    && entry.getValue().equals(current.definitionVersionNo()));
        }
        var version = policyVersions.selectOne(BtyStorePolicyVersion.beautyQuery()
                .eq(BtyStorePolicyVersion::getTenantNo, scope.tenantNo())
                .eq(BtyStorePolicyVersion::getEntityNo, scope.entityNo())
                .eq(BtyStorePolicyVersion::getPolicyVersionNo, match.policyVersionNo()));
        AppointmentPersistence.require(version != null);
        var head = policyHead(scope.entityNo(), scope.storeNo(), version.getPolicyNo());
        AppointmentPersistence.require(head != null && BtyStorePolicy.ACTIVE.equals(head.getStatus())
                && match.policyVersionNo().equals(head.getCurrentPolicyVersionNo()));
    }
    public void verifyLocked(PreparedWorkOrderScope scope) {
        var binding = scope.scope();
        for (var observed : scope.frozen().observedHeads().stream().distinct()
                .sorted(Comparator.comparing(ObservedHead::kind).thenComparing(ObservedHead::businessNo)).toList()) {
            if ("DEFINITION".equals(observed.kind())) {
                // 服务定义归商品域：按 SKU 现在的版本号乐观核对（businessNo 是 SKU 号）
                var current = definitions.current(binding.entityNo(), binding.storeNo(), observed.businessNo());
                AppointmentPersistence.require(current != null && current.revision() == observed.version()
                        && current.active()
                        && Objects.equals(current.definitionVersionNo(), observed.selectedVersionNo()));
            } else {
                var row = policyHead(binding.entityNo(), binding.storeNo(), observed.businessNo());
                AppointmentPersistence.require(row != null && row.getVersion() == observed.version()
                        && BtyStorePolicy.ACTIVE.equals(row.getStatus())
                        && Objects.equals(row.getCurrentPolicyVersionNo(), observed.selectedVersionNo()));
            }
        }
    }
    /**
     * 门店政策头不加锁，按普通读核对版本与当前版本号（乐观核对）。
     * 核对之后政策才发布的，预约仍按核对时冻结的版本走；下一次预约用新版本。
     */
    private BtyStorePolicy policyHead(String entity, String store, String policyNo) {
        return policies.selectOne(BtyStorePolicy.beautyQuery().eq(BtyStorePolicy::getTenantNo, BeautyTenant.NO)
                .eq(BtyStorePolicy::getEntityNo, entity).eq(BtyStorePolicy::getStoreNo, store)
                .eq(BtyStorePolicy::getPolicyNo, policyNo));
    }
}
