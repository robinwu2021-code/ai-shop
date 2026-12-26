package ai.neargo.shop.beauty.port;

import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.dto.AppointmentAssignmentVO;
import ai.neargo.shop.beauty.entity.BtyServiceParticipation;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.entity.BtyWorkOrder;
import ai.neargo.shop.beauty.mapper.BeautyMappers.ServiceParticipationMapper;
import ai.neargo.shop.beauty.mapper.BeautyMappers.ServiceTaskMapper;
import ai.neargo.shop.beauty.mapper.BeautyMappers.WorkOrderMapper;
import ai.neargo.shop.beauty.service.impl.AppointmentPersistence;
import ai.neargo.shop.beauty.service.impl.DisplayNames;
import ai.neargo.shop.beauty.service.impl.StorePrices;
import ai.neargo.shop.beauty.service.impl.WorkOrderCoordinator.TaskExecutionSnapshot;
import ai.neargo.shop.common.codec.Digests;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.print.api.FrozenJson;
import ai.neargo.shop.print.api.GuardDecision;
import ai.neargo.shop.print.api.PrintExecutionGuard;
import ai.neargo.shop.print.api.PrintFact;
import ai.neargo.shop.print.api.PrintFactCursor;
import ai.neargo.shop.print.api.PrintFactPage;
import ai.neargo.shop.print.api.PrintFactRef;
import ai.neargo.shop.print.api.PrintFailure;
import ai.neargo.shop.print.api.PrintScope;
import ai.neargo.shop.print.api.PrintSourceReference;
import ai.neargo.shop.print.api.Printability;
import ai.neargo.shop.spi.member.MemberQueryPort;
import ai.neargo.shop.spi.personnel.PersonnelFactsPort;
import ai.neargo.shop.spi.printing.PrintSourceFactsPort;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import ai.neargo.shop.spi.user.StoreCardQueryPort;
import ai.neargo.shop.spi.user.UserQueryPort;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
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
 * 消費憑條（做完才有）。都按工单号找，由店员按下才打。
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
    /** 任务单的来源类型，一项一张。 */
    public static final String TASK_SOURCE = "SERVICE_TASK";

    /** 工单号前缀：打印中心拿单号问每个来源，不是工单的直接跳过，不查库。 */
    private static final String WORK_ORDER_PREFIX = "BTWO";
    /** 工单上的顾客引用：会员是 {@code USER:用户号}，其余是访客。 */
    private static final String USER_REF = "USER:";
    private static final String REVISION = "1";
    private static final int FACT_NO_LENGTH = 32;
    /** 单据上不印顾客的过敏提醒，不管有没有纪录都印同一句（TDD-美业过敏提醒 §2.6）。 */
    private static final String ALLERGY_REMINDER = "施作前請看手機上的過敏提醒，並再向顧客確認";
    private static final String GUEST = "散客";
    private static final String UNNAMED_PERSON = "技師";
    private static final String UNNAMED_SERVICE = "服務";
    private static final String UNIT = "次";

    /** 一种单据：场景、来源类型、单据号里的类别位、触发码。 */
    private enum Kind {
        ORDER(SERVICE_ORDER, "SERVICE_WORK_ORDER", "BTO", "MANUAL_SERVICE_ORDER"),
        TASK(SERVICE_START, TASK_SOURCE, "BTT", "MANUAL_SERVICE_TASK"),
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

    private record Document(Kind kind, PrintFactRef ref, Instant occurredAt, FrozenJson payload) {
    }

    /**
     * 写单据要用的名字与门店时区，一张工单只查一次。
     *
     * @param customer        店员用的单据上的顾客：先会员名，再账号昵称
     * @param customerAccount 交给顾客的单据上的顾客：只用账号昵称。会员名是店员写的备注，不给顾客看
     */
    private record Names(String store, String timeZone, String customer, String customerAccount,
            Map<String, String> people, Map<String, String> goods) {
        String people(Collection<String> numbers) {
            var named = numbers.stream().map(no -> people.getOrDefault(no, UNNAMED_PERSON)).distinct()
                    .collect(Collectors.joining("、"));
            return named.isEmpty() ? UNNAMED_PERSON : named;
        }
    }

    /** 平台侧的只读查询。 */
    public record Lookups(ObjectProvider<StoreCardQueryPort> stores, ObjectProvider<UserQueryPort> users,
            ObjectProvider<PersonnelFactsPort> personnel, ObjectProvider<GoodsCatalogQueryPort> goods,
            ObjectProvider<MemberQueryPort> members, StorePrices market) {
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

    private List<Document> documents(PrintScope scope, String workOrderNo) {
        if (!BeautyTenant.NO.equals(scope.tenantNo()) || workOrderNo == null
                || !workOrderNo.startsWith(WORK_ORDER_PREFIX)) return List.of();
        var outside = new TransactionTemplate(printing.get());
        outside.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
        return outside.execute(status -> load(scope, workOrderNo));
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
        whole.put("appointmentAt", UtcTime.instant(root.getStartAt()).toString());
        whole.put("safetyNotice", notes(snapshots.values()));
        documents.add(document(Kind.ORDER, order, names, UtcTime.instant(order.getCreatedAt()), whole,
                lines(live, snapshots, names, BtyServiceTask::getQty)));
        for (var task : live) {
            var snapshot = snapshots.get(task.getTaskNo());
            var fields = fields(names, assigned(snapshot));
            fields.put("serviceTaskNo", task.getTaskNo());
            fields.put("plannedStartAt", snapshot.plannedStartAt().toInstant().toString());
            fields.put("safetyNotice", notes(List.of(snapshot)));
            documents.add(document(Kind.TASK, order, names, UtcTime.instant(task.getCreatedAt()), fields,
                    lines(List.of(task), snapshots, names, BtyServiceTask::getQty)));
        }
        if (!done.isEmpty()) {
            var fields = fields(names, actual);
            fields.put("customerDisplay", names.customerAccount);
            documents.add(document(Kind.COMPLETION, order, names, UtcTime.instant(order.getFinishedAt()), fields,
                    lines(done, snapshots, names, BtyServiceTask::getDoneQty)));
        }
        return documents;
    }

    private Document document(Kind kind, BtyWorkOrder order, Names names, Instant occurredAt,
            Map<String, Object> fields, List<Map<String, Object>> lines) {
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
        store.put("timezone", names.timeZone);
        content.put("store", store);
        content.put("source", source);
        content.put("fields", fields);
        content.put("lines", lines);
        // 先按内容得出单据号，再把单据号写进内容
        String head = kind.prefix + Long.toString(order.getId(), 36) + "-";
        String factNo = head + Digests.sha256Hex(json.writeValueAsString(content))
                .substring(0, FACT_NO_LENGTH - head.length());
        source.put("factNo", factNo);
        String text = json.writeValueAsString(content);
        var payload = new FrozenJson(text, Digests.sha256Hex(text));
        return new Document(kind, new PrintFactRef(BeautyTenant.NO, order.getEntityNo(), order.getStoreNo(),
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
        return notes.isEmpty() ? ALLERGY_REMINDER : notes + "；" + ALLERGY_REMINDER;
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
        var user = Optional.of(order.getCustomerRef()).filter(ref -> ref.startsWith(USER_REF))
                .flatMap(ref -> lookups.users().getObject().find(ref.substring(USER_REF.length())));
        String customer = user.map(found -> display(memberName(order.getEntityNo(), found.userNo()), found))
                .orElse(GUEST);
        String customerAccount = user.map(found -> display(null, found)).orElse(GUEST);
        var staff = people.isEmpty() ? Map.<String, String>of()
                : lookups.personnel().getObject().getBatch(new PersonnelFactsPort.Query(BeautyTenant.NO,
                        order.getEntityNo(), storeNo, Set.copyOf(people), clock.instant())).stream()
                        .collect(Collectors.toMap(PersonnelFactsPort.PersonnelFact::personnelNo,
                                person -> printable(person.displayName())));
        var goods = lookups.goods().getObject().getGoodsBatch(order.getEntityNo(), storeNo,
                        snapshots.stream().map(BeautyPrintSourceFactsPortImpl::goodsNo).distinct().toList()).stream()
                .collect(Collectors.toMap(GoodsCatalogQueryPort.GoodsSummary::goodsNo,
                        item -> printable(item.title())));
        return new Names(card == null ? storeNo : printable(card.storeName()),
                lookups.market().timeZone(order.getEntityNo()), printable(customer), printable(customerAccount),
                staff, goods);
    }

    /** 会员在本店登记的名字；不是会员、没登记、会员那边查不到都为空，不影响打印。 */
    private String memberName(String entityNo, String userNo) {
        var member = DisplayNames.quietly("会员名", Map.<String, MemberQueryPort.MemberBrief>of(),
                () -> lookups.members().getObject().membersAmong(entityNo, Set.of(userNo))).get(userNo);
        return member == null ? null : member.name();
    }

    /** 称呼加电话尾号；没给名字就用账号昵称。 */
    private static String display(String given, UserQueryPort.UserBrief user) {
        String name = Stream.of(Objects.toString(given, ""), Objects.toString(user.nickname(), ""))
                .filter(each -> !each.isBlank()).findFirst().orElse("顧客");
        return user.phoneTail() == null || user.phoneTail().isBlank() ? name
                : name + "（尾號 " + user.phoneTail() + "）";
    }

    /** 小票上不能有控制字符，打印中心见到会拒绝整张。 */
    private static String printable(String text) {
        return text.replaceAll("\\p{Cntrl}+", " ").strip();
    }
}
