package ai.neargo.shop.beauty.port;

import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.dto.AppointmentAssignmentVO;
import ai.neargo.shop.beauty.entity.BtyAppointment;
import ai.neargo.shop.beauty.entity.BtyServiceParticipation;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.entity.BtyWorkOrder;
import ai.neargo.shop.beauty.mapper.BeautyMappers.ServiceParticipationMapper;
import ai.neargo.shop.beauty.mapper.BeautyMappers.ServiceTaskMapper;
import ai.neargo.shop.beauty.mapper.BeautyMappers.WorkOrderMapper;
import ai.neargo.shop.beauty.service.impl.AppointmentPersistence;
import ai.neargo.shop.beauty.service.impl.WorkOrderCoordinator.TaskExecutionSnapshot;
import ai.neargo.shop.print.api.FrozenJson;
import ai.neargo.shop.print.api.GuardDecision;
import ai.neargo.shop.print.api.PrintExecutionGuard;
import ai.neargo.shop.print.api.PrintFact;
import ai.neargo.shop.print.api.PrintFactCursor;
import ai.neargo.shop.print.api.PrintFactPage;
import ai.neargo.shop.print.api.PrintFactRef;
import ai.neargo.shop.print.api.PrintFailure;
import ai.neargo.shop.print.api.PrintHashes;
import ai.neargo.shop.print.api.PrintScope;
import ai.neargo.shop.print.api.PrintSourceReference;
import ai.neargo.shop.print.api.Printability;
import ai.neargo.shop.spi.personnel.PersonnelFactsPort;
import ai.neargo.shop.spi.printing.PrintSourceFactsPort;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import ai.neargo.shop.spi.user.StoreCardQueryPort;
import ai.neargo.shop.spi.user.UserQueryPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * 美业的三种单据交给打印中心（TDD-美业通知提醒与单据打印 AC13、AC14）：服務單（一张工单一张）、任務單（一项一张）、
 * 消費憑條（做完才有）。都按工单号找，任務單也能按任务号找，由店员按下才打。
 *
 * <p>单据不留底，每次从工单现算；单据号 = 类别 + 工单行号 + 内容摘要。内容没变就是同一张，再打走补打；
 * 换了技师、撤了项目就是新的一张。打过的那份由打印中心冻结，补打用的是它。
 *
 * <p>打印中心在自己的事务里取内容，而人员姓名要在事务外读，所以先挂起打印事务。
 */
public class BeautyPrintSourceFactsPortImpl implements PrintSourceFactsPort {
    public static final String SERVICE_ORDER = "SERVICE_ORDER";
    public static final String SERVICE_START = "SERVICE_START";
    public static final String SERVICE_COMPLETE = "SERVICE_COMPLETE";

    /** 工单号前缀：打印中心拿单号问每个来源，不是工单的直接跳过，不查库。 */
    private static final String WORK_ORDER_PREFIX = "BTWO";
    /** 任务号前缀：拿任务号来问的只回这一项的任务单。 */
    private static final String TASK_PREFIX = "BTST";
    /** 工单上的顾客引用：会员是 {@code USER:用户号}，其余是访客。 */
    private static final String USER_REF = "USER:";
    private static final String REVISION = "1";
    private static final int FACT_NO_LENGTH = 32;
    private static final String NO_NOTES = "無特別註記，施作前請再向顧客確認過敏與禁忌";
    private static final String GUEST = "散客";
    private static final String UNNAMED_PERSON = "技師";
    private static final String UNNAMED_SERVICE = "服務";
    private static final String UNIT = "次";

    /** 一种单据：场景、来源类型、单据号里的类别位、触发码。 */
    private enum Kind {
        ORDER(SERVICE_ORDER, "SERVICE_WORK_ORDER", "BTO", "MANUAL_SERVICE_ORDER"),
        TASK(SERVICE_START, "SERVICE_TASK", "BTT", "MANUAL_SERVICE_TASK"),
        COMPLETION(SERVICE_COMPLETE, "SERVICE_COMPLETION", "BTC", "MANUAL_SERVICE_COMPLETE");

        private final String scene;
        private final String sourceType;
        private final String prefix;
        private final String trigger;

        Kind(String scene, String sourceType, String prefix, String trigger) {
            this.scene = scene;
            this.sourceType = sourceType;
            this.prefix = prefix;
            this.trigger = trigger;
        }

        static Kind of(String sourceType) {
            return Stream.of(values()).filter(kind -> kind.sourceType.equals(sourceType)).findFirst()
                    .orElseThrow(() -> new PrintFailure("print.sourceMismatch"));
        }
    }

    /** @param taskNo 任务单是哪一项的；另两种为空 */
    private record Document(Kind kind, String taskNo, PrintFactRef ref, Instant occurredAt, FrozenJson payload) {
    }

    /** 写单据要用的名字，一张工单只查一次。 */
    private record Names(String store, String customer, Map<String, String> people,
            Map<String, String> goods) {
        String people(Collection<String> numbers) {
            var named = numbers.stream().map(no -> people.getOrDefault(no, UNNAMED_PERSON)).distinct()
                    .collect(Collectors.joining("、"));
            return named.isEmpty() ? UNNAMED_PERSON : named;
        }
    }

    /** 平台侧的只读查询。 */
    public record Lookups(ObjectProvider<StoreCardQueryPort> stores, ObjectProvider<UserQueryPort> users,
            ObjectProvider<PersonnelFactsPort> personnel, ObjectProvider<GoodsCatalogQueryPort> goods) {
    }

    private final AppointmentPersistence db;
    private final WorkOrderMapper orders;
    private final ServiceTaskMapper tasks;
    private final ServiceParticipationMapper participations;
    private final Lookups lookups;
    private final ObjectMapper json;
    private final Supplier<PlatformTransactionManager> printing;
    private final Clock clock;

    public BeautyPrintSourceFactsPortImpl(AppointmentPersistence db, WorkOrderMapper orders, ServiceTaskMapper tasks,
            ServiceParticipationMapper participations, Lookups lookups, ObjectMapper json,
            Supplier<PlatformTransactionManager> printing, Clock clock) {
        this.db = db;
        this.orders = orders;
        this.tasks = tasks;
        this.participations = participations;
        this.lookups = lookups;
        this.json = json;
        this.printing = printing;
        this.clock = clock;
    }

    @Override
    public Set<String> sourceTypes() {
        return Stream.of(Kind.values()).map(kind -> kind.sourceType).collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public Set<String> scenes() {
        return Stream.of(Kind.values()).map(kind -> kind.scene).collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public List<PrintFactRef> referencesByOrder(PrintScope scope, String orderNo) {
        return documents(scope, orderNo).stream().map(Document::ref).toList();
    }

    @Override
    public PrintFactRef resolveReference(PrintSourceReference reference, PrintScope scope) {
        var kind = Kind.of(reference.type());
        if (!kind.scene.equals(reference.scene())) throw new PrintFailure("print.sourceMismatch");
        var found = documents(scope, reference.no()).stream().filter(document -> document.kind == kind)
                .map(Document::ref)
                .filter(ref -> reference.factNo() == null || reference.factNo().equals(ref.factNo())).toList();
        if (found.size() != 1) throw new PrintFailure("print.factNotFound");
        return found.getFirst();
    }

    @Override
    public PrintFact snapshot(PrintFactRef ref) {
        var scope = new PrintScope(ref.tenantNo(), ref.entityNo(), ref.storeNo());
        var document = documents(scope, workOrderNo(ref)).stream().filter(d -> d.ref.equals(ref)).findFirst()
                .orElseThrow(() -> new PrintFailure("print.factNotFound"));
        return new PrintFact(ref, null, null, document.kind.trigger, ref.factNo(), document.occurredAt, 1,
                document.payload, Printability.READY, null, List.of());
    }

    /** 没有自动打印，也就没有要补的。 */
    @Override
    public PrintFactPage scan(PrintFactCursor cursor, int limit) {
        return new PrintFactPage(List.of(), cursor, false);
    }

    /** 已经按下去的照出：单据写的是按下那一刻的内容，之后改了再打一张新的。 */
    @Override
    public PrintExecutionGuard executionGuard(PrintFactRef ref) {
        Kind.of(ref.sourceType());
        return new PrintExecutionGuard(true, GuardDecision.ALLOW_HISTORICAL_RECEIPT, ref.bizRevision(), false,
                "BEAUTY_DOCUMENT_AS_PRINTED");
    }

    private String workOrderNo(PrintFactRef ref) {
        var kind = Kind.of(ref.sourceType());
        int mark = ref.factNo().indexOf('-');
        if (!ref.factNo().startsWith(kind.prefix) || mark < 0) throw new PrintFailure("print.factNotFound");
        BtyWorkOrder order;
        try {
            order = orders.selectById(Long.parseLong(ref.factNo().substring(kind.prefix.length(), mark), 36));
        } catch (NumberFormatException damaged) {
            throw new PrintFailure("print.factNotFound");
        }
        if (order == null) throw new PrintFailure("print.factNotFound");
        return order.getWorkOrderNo();
    }

    /** @param sourceNo 工单号，或任务号 */
    private List<Document> documents(PrintScope scope, String sourceNo) {
        if (!BeautyTenant.NO.equals(scope.tenantNo()) || sourceNo == null) return List.of();
        boolean one = sourceNo.startsWith(TASK_PREFIX);
        if (!one && !sourceNo.startsWith(WORK_ORDER_PREFIX)) return List.of();
        var outside = new TransactionTemplate(printing.get());
        outside.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
        return outside.execute(status -> one ? ofTask(scope, sourceNo) : load(scope, sourceNo));
    }

    private List<Document> ofTask(PrintScope scope, String taskNo) {
        var task = tasks.selectOne(Wrappers.<BtyServiceTask>lambdaQuery()
                .eq(BtyServiceTask::getTenantNo, BeautyTenant.NO).eq(BtyServiceTask::getEntityNo, scope.entityNo())
                .eq(BtyServiceTask::getTaskNo, taskNo));
        if (task == null) return List.of();
        return load(scope, task.getWorkOrderNo()).stream().filter(d -> taskNo.equals(d.taskNo)).toList();
    }

    private List<Document> load(PrintScope scope, String workOrderNo) {
        var order = orders.selectScoped(scope.entityNo(), scope.storeNo(), workOrderNo);
        if (order == null) return List.of();
        var live = tasks.selectForWorkOrder(scope.entityNo(), scope.storeNo(), workOrderNo).stream()
                .filter(task -> !BtyServiceTask.VOIDED.equals(task.getStatus())).toList();
        if (live.isEmpty()) return List.of();
        var root = db.root(scope.entityNo(), scope.storeNo(), order.getAppointmentNo());
        var snapshots = live.stream().collect(Collectors.toMap(BtyServiceTask::getTaskNo,
                task -> json.readValue(task.getExecutionSnapshot(), TaskExecutionSnapshot.class)));
        boolean finished = Set.of(BtyWorkOrder.SERVICE_FINISHED, BtyWorkOrder.CLOSED).contains(order.getStatus());
        var done = finished ? live.stream().filter(task -> task.getDoneQty().signum() > 0).toList()
                : List.<BtyServiceTask>of();
        var actual = done.stream().flatMap(task -> participations.selectForTask(scope.entityNo(), scope.storeNo(),
                workOrderNo, task.getTaskNo()).stream()).map(BtyServiceParticipation::getPersonnelNo).distinct().toList();
        var planned = live.stream().flatMap(task -> assigned(snapshots.get(task.getTaskNo())).stream()).distinct()
                .toList();
        var names = names(order, snapshots.values(), Stream.concat(planned.stream(), actual.stream()).distinct()
                .toList());

        var documents = new ArrayList<Document>();
        var whole = fields(names, planned);
        whole.put("appointmentAt", utc(root.getStartAt()).toString());
        whole.put("safetyNotice", notes(snapshots.values()));
        documents.add(document(Kind.ORDER, null, order, root, names, utc(order.getCreatedAt()), whole,
                lines(live, snapshots, names, BtyServiceTask::getQty)));
        for (var task : live) {
            var snapshot = snapshots.get(task.getTaskNo());
            var fields = fields(names, assigned(snapshot));
            fields.put("serviceTaskNo", task.getTaskNo());
            fields.put("plannedStartAt", snapshot.plannedStartAt().toInstant().toString());
            fields.put("safetyNotice", notes(List.of(snapshot)));
            documents.add(document(Kind.TASK, task.getTaskNo(), order, root, names, utc(task.getCreatedAt()), fields,
                    lines(List.of(task), snapshots, names, BtyServiceTask::getQty)));
        }
        if (!done.isEmpty()) {
            documents.add(document(Kind.COMPLETION, null, order, root, names, utc(order.getFinishedAt()),
                    fields(names, actual), lines(done, snapshots, names, BtyServiceTask::getDoneQty)));
        }
        return documents;
    }

    private Document document(Kind kind, String taskNo, BtyWorkOrder order, BtyAppointment root, Names names,
            Instant occurredAt, Map<String, Object> fields, List<Map<String, Object>> lines) {
        var source = new TreeMap<String, Object>();
        source.put("type", kind.sourceType);
        source.put("no", order.getWorkOrderNo());
        source.put("revision", REVISION);
        source.put("occurredAt", occurredAt.toString());
        var content = new TreeMap<String, Object>();
        content.put("scene", kind.scene);
        content.put("payloadSchemaVersion", 1);
        var store = new TreeMap<String, Object>();
        store.put("name", names.store);
        store.put("timezone", root.getTimezone());
        content.put("store", store);
        content.put("source", source);
        content.put("fields", fields);
        content.put("lines", lines);
        // 先按内容得出单据号，再把单据号写进内容
        String head = kind.prefix + Long.toString(order.getId(), 36) + "-";
        String factNo = head + PrintHashes.sha256(json.writeValueAsString(content))
                .substring(0, FACT_NO_LENGTH - head.length());
        source.put("factNo", factNo);
        String text = json.writeValueAsString(content);
        var payload = new FrozenJson(text, PrintHashes.sha256(text));
        return new Document(kind, taskNo, new PrintFactRef(BeautyTenant.NO, order.getEntityNo(), order.getStoreNo(),
                kind.sourceType, factNo, REVISION, kind.scene, payload.sha256()), occurredAt, payload);
    }

    private static Map<String, Object> fields(Names names, Collection<String> people) {
        var fields = new TreeMap<String, Object>();
        fields.put("customerDisplay", names.customer);
        fields.put("personnelDisplay", names.people(people));
        return fields;
    }

    private static List<Map<String, Object>> lines(List<BtyServiceTask> rows,
            Map<String, TaskExecutionSnapshot> snapshots, Names names, Function<BtyServiceTask, BigDecimal> quantity) {
        return rows.stream().map(task -> {
            Map<String, Object> line = new TreeMap<>();
            line.put("lineRef", task.getTaskNo());
            line.put("title", names.goods.getOrDefault(goodsNo(snapshots.get(task.getTaskNo())), UNNAMED_SERVICE));
            line.put("quantity", quantity.apply(task).stripTrailingZeros().toPlainString());
            line.put("unit", UNIT);
            return line;
        }).toList();
    }

    private static String notes(Collection<TaskExecutionSnapshot> snapshots) {
        String notes = snapshots.stream().flatMap(snapshot -> snapshot.taskSnapshot().notes().stream())
                .map(BeautyPrintSourceFactsPortImpl::printable).filter(note -> !note.isEmpty()).distinct().sorted()
                .collect(Collectors.joining("；"));
        return notes.isEmpty() ? NO_NOTES : notes;
    }

    private static List<String> assigned(TaskExecutionSnapshot snapshot) {
        return snapshot.assignments().stream().map(AppointmentAssignmentVO::personnelNo).filter(Objects::nonNull)
                .distinct().toList();
    }

    private static String goodsNo(TaskExecutionSnapshot snapshot) {
        return snapshot.taskSnapshot().goodsNo();
    }

    private Names names(BtyWorkOrder order, Collection<TaskExecutionSnapshot> snapshots, List<String> people) {
        String storeNo = order.getStoreNo();
        var card = lookups.stores().getObject().cards(List.of(storeNo)).get(storeNo);
        String customer = Optional.of(order.getCustomerRef()).filter(ref -> ref.startsWith(USER_REF))
                .flatMap(ref -> lookups.users().getObject().find(ref.substring(USER_REF.length()))).map(user -> {
                    String name = user.nickname() == null || user.nickname().isBlank() ? "顧客" : user.nickname();
                    return user.phoneTail() == null || user.phoneTail().isBlank() ? name
                            : name + "（尾號 " + user.phoneTail() + "）";
                }).orElse(GUEST);
        var staff = people.isEmpty() ? Map.<String, String>of()
                : lookups.personnel().getObject().getBatch(new PersonnelFactsPort.Query(BeautyTenant.NO,
                        order.getEntityNo(), storeNo, Set.copyOf(people), clock.instant())).stream()
                        .collect(Collectors.toMap(PersonnelFactsPort.PersonnelFact::personnelNo,
                                person -> printable(person.displayName())));
        var goods = lookups.goods().getObject().getGoodsBatch(order.getEntityNo(), storeNo,
                        snapshots.stream().map(BeautyPrintSourceFactsPortImpl::goodsNo).distinct().toList()).stream()
                .collect(Collectors.toMap(GoodsCatalogQueryPort.GoodsSummary::goodsNo,
                        item -> printable(item.title())));
        return new Names(card == null ? storeNo : printable(card.storeName()), printable(customer),
                staff, goods);
    }

    /** 小票上不能有控制字符，打印中心见到会拒绝整张。 */
    private static String printable(String text) {
        return text.replaceAll("\\p{Cntrl}+", " ").strip();
    }

    private static Instant utc(LocalDateTime at) {
        return at.toInstant(ZoneOffset.UTC);
    }
}
