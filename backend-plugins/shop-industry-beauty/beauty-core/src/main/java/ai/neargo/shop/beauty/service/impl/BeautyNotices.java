package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.auth.Realm;
import ai.neargo.shop.beauty.booking.entity.RsvScheduleRule;
import ai.neargo.shop.beauty.dto.AppointmentAssignmentVO;
import ai.neargo.shop.beauty.dto.AppointmentPlanItemVO;
import ai.neargo.shop.beauty.entity.BtyAppointment;
import ai.neargo.shop.beauty.entity.BtyAppointmentArrangement;
import ai.neargo.shop.beauty.entity.BtyItemProposal;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.entity.BtyWorkOrder;
import ai.neargo.shop.event.AfterCommit;
import ai.neargo.shop.event.EventPublisher;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.spi.notify.BusinessNotice;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import ai.neargo.shop.spi.user.MerchantStaffPort;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.IntSupplier;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * 美业发出的所有通知（TDD-美业通知提醒与单据打印）：文案、收件人与通知号只在这里定，送达归通知域（{@link BusinessNotice}）。
 * 都在业务提交之后、事务之外拼好再发，出错只记日志，不影响业务。通知号由业务事实推出，同一件事重复发，每人只收一次。
 * 没有平台事件总线的独立部署不发。
 */
public final class BeautyNotices {
    private static final String LABEL = "beauty.notice";
    private static final String APPOINTMENT = "APPOINTMENT";
    private static final String WORK_ORDER = "WORK_ORDER";
    private static final String STORE_ORDER = "STORE_ORDER";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("M月d日 HH:mm");
    private static final List<String> FRONT_DESK = List.of(MerchantStaffPort.ROLE_MANAGER,
            MerchantStaffPort.ROLE_BEAUTY_MANAGER, MerchantStaffPort.ROLE_CLERK);
    private static final List<String> MANAGERS = List.of(MerchantStaffPort.ROLE_MANAGER,
            MerchantStaffPort.ROLE_BEAUTY_MANAGER);
    /** 正文里最多列几项服务。 */
    private static final int NAMED_SERVICES = 3;

    private final ObjectProvider<EventPublisher> events;
    private final ObjectProvider<GoodsCatalogQueryPort> goods;
    private final AppointmentPersistence db;
    private final StorePrices market;
    private final PlatformTransactionManager industry;

    public BeautyNotices(ObjectProvider<EventPublisher> events, ObjectProvider<GoodsCatalogQueryPort> goods,
            AppointmentPersistence db, StorePrices market, PlatformTransactionManager industry) {
        this.events = events;
        this.goods = goods;
        this.db = db;
        this.market = market;
        this.industry = industry;
    }

    // ---------------------------------------------------------------- 预约

    /**
     * 预约变更落地之后：告诉顾客；顾客自己操作的告诉前台；技师的安排变了告诉本人。现场客人就在店里，由开单时通知技师。
     *
     * @param replaced 被取代的修订号，新约为空或 0
     */
    void appointmentChanged(BtyAppointment root, BtyAppointmentArrangement revision, Long replaced) {
        if (BtyAppointment.WALK_IN.equals(root.getSource())) return;
        String action = revision.getAction();
        var released = BtyAppointment.CANCELLED.equals(root.getStatus())
                || BtyAppointment.NO_SHOW.equals(root.getStatus());
        after(() -> {
            var current = plan(revision);
            String number = String.valueOf(revision.getArrangementRevision());
            String what = services(root, current.items());
            String when = time(root.getStartAt(), root);
            // 爽约不打扰顾客；到店后改的，人就在店里
            String title = switch (action) {
                case "CREATE" -> "預約已確認";
                case "CHANGE" -> "預約已更改";
                case "CANCEL" -> "預約已取消";
                default -> null;
            };
            if (title != null) {
                customer(BusinessNotice.SERVICE_APPOINTMENT, root, title, switch (action) {
                    case "CREATE" -> when + " 的 " + what + " 已約好。";
                    case "CHANGE" -> "改到 " + when + "，" + what + "。";
                    default -> when + " 的 " + what + " 已取消。";
                }, number);
                if (Realm.CONSUMER.name().equals(revision.getActorRealm())) {
                    frontDesk(root.getEntityNo(), root.getStoreNo(), "CREATE".equals(action) ? "顧客新預約"
                            : "CHANGE".equals(action) ? "顧客改了預約" : "顧客取消了預約", when + "，" + what + "。",
                            root.getAppointmentNo(), number);
                }
            }
            var before = replaced == null || replaced == 0 ? Map.<String, Work>of()
                    : works(plan(db.arrangement(root, replaced)));
            staffChanged(root, before, released ? Map.of() : works(current), number);
        });
    }

    /** 还没到店就整单退款，预约随之取消（不经预约变更）。 */
    void appointmentReleased(BtyAppointment root) {
        after(() -> {
            var plan = plan(db.currentArrangement(root));
            customer(BusinessNotice.SERVICE_APPOINTMENT, root, "預約已取消", time(root.getStartAt(), root) + " 的 "
                    + services(root, plan.items()) + " 已退款，預約同時取消。", "REFUNDED");
            staffChanged(root, works(plan), Map.of(), "REFUNDED");
        });
    }

    /** 到店前一天的提醒；通知号带开始时间，改约后按新时间再提醒一次。 */
    void appointmentDue(BtyAppointment root) {
        after(() -> customer(BusinessNotice.SERVICE_APPOINTMENT, root, "預約提醒", time(root.getStartAt(), root)
                + " 有預約：" + services(root, plan(db.currentArrangement(root)).items()) + "。如需改期，請提早聯絡門市。",
                "DUE", root.getStartAt().toString()));
    }

    private void staffChanged(BtyAppointment root, Map<String, Work> before, Map<String, Work> after, String number) {
        after.forEach((person, work) -> {
            var old = before.get(person);
            if (work.equals(old)) return;
            staff(root, person, old == null ? "有新的預約派給你" : "你的預約有更改", describe(root, work), number);
        });
        before.forEach((person, work) -> {
            if (after.containsKey(person)) return;
            staff(root, person, "這個預約不用你做了", describe(root, work), number);
        });
    }

    // ---------------------------------------------------------------- 派工与换人

    /** 顾客到店开了单，或到店后加了项目：告诉做这几项的技师。 */
    void tasksOpened(String store, String appointmentNo, List<BtyServiceTask> tasks) {
        after(() -> tasksNotice(store, appointmentNo, tasks, "顧客已到店，可以開始服務"));
    }

    /** 还没开工的项目因退款或撤单作废：告诉原本要做的技师。没有一项开过工、整单作废的也走这里。 */
    void tasksVoided(BtyWorkOrder order, List<BtyServiceTask> tasks) {
        var unstarted = tasks.stream().filter(task -> task.getStartedAt() == null).toList();
        after(() -> tasksNotice(order.getStoreNo(), order.getAppointmentNo(), unstarted, "這項服務不用做了"));
    }

    private void tasksNotice(String store, String appointmentNo, List<BtyServiceTask> tasks, String title) {
        if (tasks.isEmpty() || appointmentNo == null) return;
        var root = db.root(tasks.getFirst().getEntityNo(), store, appointmentNo);
        var people = new LinkedHashMap<String, List<BtyServiceTask>>();
        for (var task : tasks) {
            for (var person : people(task)) people.computeIfAbsent(person, key -> new ArrayList<>()).add(task);
        }
        people.forEach((person, mine) -> publish(new BusinessNotice(BusinessNotice.SERVICE_TASK, root.getEntityNo(),
                store, null, List.of(person), null, title, describe(root, work(mine)), WORK_ORDER,
                mine.getFirst().getWorkOrderNo()),
                person, mine.stream().map(BtyServiceTask::getTaskNo).sorted().collect(Collectors.joining(","))));
    }

    /**
     * 换了技师：接手的人一定告诉；被换下的人不是自己转出去的才告诉。
     *
     * @param task   换人之前锁住的任务行（时间与项目不随换人改变的部分取自它）
     * @param byself 技师本人转出去的
     */
    void handedOver(BtyAppointment root, BtyServiceTask task, String from, TaskReassignment.Assignee to, String reason,
            boolean byself) {
        after(() -> {
            String what = services(root.getEntityNo(), root.getStoreNo(), List.of(goodsNo(task)));
            boolean started = !BtyServiceTask.PENDING.equals(task.getStatus());
            String version = String.valueOf(task.getVersion());
            task(task, root, to.personnelNo(), "有一項服務轉給你", (started ? "正在做的 " : "還沒開始的 ") + what
                    + "，由你接手。原因：" + reason, version);
            if (!byself) task(task, root, from, "你的服務已換人", what + " 改由 " + to.displayName() + " 做。原因："
                    + reason, version);
        });
    }

    private void task(BtyServiceTask task, BtyAppointment root, String person, String title, String body,
            String version) {
        publish(new BusinessNotice(BusinessNotice.SERVICE_TASK, root.getEntityNo(), root.getStoreNo(), null,
                List.of(person), null, title, body, WORK_ORDER, task.getWorkOrderNo()), person, task.getTaskNo(),
                version);
    }

    // ---------------------------------------------------------------- 加项确认

    /** 请顾客确认加一项。散客没有账号可发，由店员出示服务单码。 */
    void itemProposed(BtyItemProposal row) {
        after(() -> customer(BusinessNotice.SERVICE_APPOINTMENT,
                db.root(row.getEntityNo(), row.getStoreNo(), row.getAppointmentNo()), "有一項加項等你確認",
                added(row) + "，" + money(row.getCurrency(), row.getPriceMinor()) + "，約多 " + row.getAddedMinutes()
                        + " 分鐘。請在 10 分鐘內確認，不確認就不會加。", row.getProposalNo()));
    }

    /** 顾客同意或不同意：告诉前台。 */
    void itemDecided(BtyItemProposal row, boolean agreed) {
        after(() -> frontDesk(row.getEntityNo(), row.getStoreNo(), agreed ? "顧客同意加項" : "顧客不加這一項",
                added(row) + (agreed ? " 已加到服務單。" : " 沒有加，原來的服務單不變。"), row.getAppointmentNo(),
                row.getProposalNo()));
    }

    private String added(BtyItemProposal row) {
        return services(row.getEntityNo(), row.getStoreNo(), List.of(row.getGoodsNo()));
    }

    // ---------------------------------------------------------------- 超时与冲突

    /** 过了预计结束还没做完；延长之后预计结束变了，再过点会再提醒一次。 */
    void overdue(BtyAppointment root, String itemNo, String goodsNo, String person, LocalDateTime expectedEndAt) {
        after(() -> publish(new BusinessNotice(BusinessNotice.SERVICE_TASK, root.getEntityNo(), root.getStoreNo(),
                null, List.of(person), null, "服務已超過預計時間",
                services(root.getEntityNo(), root.getStoreNo(), List.of(goodsNo)) + " 預計 "
                        + time(expectedEndAt, root) + " 做完。做完請按完成，還要做請按延長。",
                WORK_ORDER, root.getWorkOrderNo()), person, itemNo, expectedEndAt.toString()));
    }

    /** 前一位拖过了点，这张预约要等。 */
    void overlapped(String entity, String store, String appointmentNo) {
        after(() -> {
            var root = db.root(entity, store, appointmentNo);
            frontDesk(entity, store, "下一位顧客要等", time(root.getStartAt(), root) + " 的預約，前一位還沒做完。請到「待處理」安排。",
                    appointmentNo, "OVERLAP", root.getStartAt().toString());
        });
    }

    /** 登记了请假或停约；{@code affected} 是因此受影响的预约数，没有就不发。 */
    void scheduleBlocked(RsvScheduleRule rule, IntSupplier affected) {
        after(() -> {
            int count = affected.getAsInt();
            if (count == 0) return;
            boolean leave = RsvScheduleRule.LEAVE.equals(rule.getRuleType());
            publish(new BusinessNotice(BusinessNotice.SERVICE_SCHEDULE, rule.getEntityNo(), rule.getStoreNo(), null,
                    null, FRONT_DESK, leave ? "請假影響到預約" : "停約影響到預約",
                    "有 " + count + " 個預約需要改期或換人，請到「待處理」安排。", "SCHEDULE_EXCEPTION", rule.getRuleNo()));
        });
    }

    // ---------------------------------------------------------------- 收退款

    /** 付清了；散客没有顾客号，收不到。 */
    public void paid(String entity, String store, String storeOrderNo, String userNo, String currency, long minor) {
        after(() -> payment(entity, store, storeOrderNo, userNo, "付款成功", "已收到 " + money(currency, minor) + "。",
                "PAID"));
    }

    /** 一笔退款落了账；同一张单可以分几次退，各发一次。 */
    public void refunded(String entity, String store, String storeOrderNo, String userNo, String currency, long minor,
            String refundNo) {
        after(() -> payment(entity, store, storeOrderNo, userNo, "退款成功", "已退款 " + money(currency, minor)
                + "，入帳時間依付款方式而定。", refundNo));
    }

    private void payment(String entity, String store, String storeOrderNo, String userNo, String title, String body,
            String key) {
        if (userNo == null) return;
        publish(new BusinessNotice(BusinessNotice.SERVICE_PAYMENT, entity, store, userNo, null, null, title, body,
                STORE_ORDER, storeOrderNo), key);
    }

    /** 系统自己收不了尾的收退款；{@code unused} 是收了款没用上，否则是退了款没收尾。 */
    void tradeException(BtyServiceSubmission row, boolean unused) {
        after(() -> publish(new BusinessNotice(BusinessNotice.SERVICE_TRADE_EXCEPTION, row.getEntityNo(),
                row.getStoreNo(), null, null, MANAGERS, unused ? "有一筆收款沒對應到服務" : "有一筆退款還沒處理完",
                unused ? "錢已經收了，但沒有對應的服務。請到「待處理」查看，需要時退款。"
                        : "錢已經退了，時段或服務單還沒收好。系統會繼續重試，請到「待處理」查看。",
                STORE_ORDER, row.getStoreOrderNo()), String.valueOf(unused), row.getSubmissionNo()));
    }

    // ---------------------------------------------------------------- 共用

    private void after(Runnable compose) {
        AfterCommit.runOutsideTransaction(LABEL, industry, compose);
    }

    private void customer(String scene, BtyAppointment root, String title, String body, String... key) {
        if (root.getCustomerRef() == null) return;
        publish(new BusinessNotice(scene, root.getEntityNo(), root.getStoreNo(), root.getCustomerRef(), null, null,
                title, body, APPOINTMENT, root.getAppointmentNo()), key);
    }

    private void frontDesk(String entity, String store, String title, String body, String appointmentNo,
            String... key) {
        publish(new BusinessNotice(BusinessNotice.SERVICE_SCHEDULE, entity, store, null, null, FRONT_DESK, title, body,
                APPOINTMENT, appointmentNo), key);
    }

    private void staff(BtyAppointment root, String person, String title, String body, String number) {
        publish(new BusinessNotice(BusinessNotice.SERVICE_TASK, root.getEntityNo(), root.getStoreNo(), null,
                List.of(person), null, title, body, APPOINTMENT, root.getAppointmentNo()), person, number);
    }

    /** 通知号由场景、标题、单号与 {@code key} 推出：同一件事恒等，业务内容变了就是另一条。 */
    private void publish(BusinessNotice notice, String... key) {
        var publisher = events.getIfAvailable();
        if (publisher == null) return;
        String identity = IdempotencyScope.requestHash("BEAUTY_NOTICE_V1", notice.scene(), notice.title(),
                notice.entityNo(), notice.bizNo(), String.join("\n", key));
        publisher.publish("BTNO" + identity.substring(0, 40), notice);
    }

    /** 一位技师要做的项目：最早的开始时间与商品号。 */
    private record Work(Instant startAt, List<String> goodsNos) { }

    private Map<String, Work> works(AppointmentMatching.Snapshot plan) {
        var goodsNos = plan.items().stream().collect(Collectors.toMap(AppointmentPlanItemVO::appointmentItemNo,
                AppointmentPlanItemVO::goodsNo));
        var mine = plan.assignments().stream().filter(a -> a.personnelNo() != null)
                .collect(Collectors.groupingBy(AppointmentAssignmentVO::personnelNo, LinkedHashMap::new,
                        Collectors.toList()));
        var result = new LinkedHashMap<String, Work>();
        mine.forEach((person, rows) -> result.put(person, new Work(earliest(rows.stream()
                .map(AppointmentAssignmentVO::startAt).toList()), rows.stream()
                .map(AppointmentAssignmentVO::appointmentItemNo).distinct().map(goodsNos::get).toList())));
        return result;
    }

    private Work work(List<BtyServiceTask> tasks) {
        return new Work(earliest(tasks.stream().map(task -> snapshot(task).plannedStartAt()).toList()),
                tasks.stream().map(this::goodsNo).toList());
    }

    private static Instant earliest(Collection<OffsetDateTime> times) {
        return times.stream().filter(Objects::nonNull).map(OffsetDateTime::toInstant).min(Comparator.naturalOrder())
                .orElse(null);
    }

    private List<String> people(BtyServiceTask task) {
        var assignments = snapshot(task).assignments();
        return assignments == null ? List.of() : assignments.stream().map(AppointmentAssignmentVO::personnelNo)
                .filter(Objects::nonNull).distinct().toList();
    }

    private String goodsNo(BtyServiceTask task) {
        return snapshot(task).taskSnapshot().goodsNo();
    }

    private WorkOrderCoordinator.TaskExecutionSnapshot snapshot(BtyServiceTask task) {
        return db.json.readValue(task.getExecutionSnapshot(), WorkOrderCoordinator.TaskExecutionSnapshot.class);
    }

    private AppointmentMatching.Snapshot plan(BtyAppointmentArrangement revision) {
        return db.json.readValue(revision.getSnapshot(), AppointmentMatching.Snapshot.class);
    }

    private String describe(BtyAppointment root, Work work) {
        String what = services(root.getEntityNo(), root.getStoreNo(), work.goodsNos());
        return work.startAt() == null ? what + "。"
                : time(LocalDateTime.ofInstant(work.startAt(), ZoneOffset.UTC), root) + "，" + what + "。";
    }

    private String services(BtyAppointment root, List<AppointmentPlanItemVO> items) {
        return services(root.getEntityNo(), root.getStoreNo(), items.stream().map(AppointmentPlanItemVO::goodsNo)
                .toList());
    }

    /** 「剪髮、染髮×2 等 4 項」；名称查不到的只写「服務」。 */
    private String services(String entity, String store, List<String> goodsNos) {
        var catalog = goods.getIfAvailable();
        var names = catalog == null || goodsNos.isEmpty() ? Map.<String, String>of()
                : catalog.getGoodsBatch(entity, store, goodsNos.stream().distinct().toList()).stream()
                        .collect(Collectors.toMap(GoodsCatalogQueryPort.GoodsSummary::goodsNo,
                                GoodsCatalogQueryPort.GoodsSummary::title));
        var counts = goodsNos.stream().collect(Collectors.groupingBy(no -> names.getOrDefault(no, "服務"),
                LinkedHashMap::new, Collectors.counting()));
        String listed = counts.entrySet().stream().limit(NAMED_SERVICES)
                .map(e -> e.getValue() == 1 ? e.getKey() : e.getKey() + "×" + e.getValue())
                .collect(Collectors.joining("、"));
        return counts.size() <= NAMED_SERVICES ? listed : listed + " 等 " + goodsNos.size() + " 項";
    }

    /** 写店里的时间：时区现取门店的，不看预约上记的（以前的预约记成了 UTC）。 */
    private String time(LocalDateTime utc, BtyAppointment root) {
        return TIME.format(utc.atOffset(ZoneOffset.UTC)
                .atZoneSameInstant(ZoneId.of(market.timeZone(root.getEntityNo()))));
    }

    private static String money(String currency, long minor) {
        var amount = BigDecimal.valueOf(minor, Currency.getInstance(currency).getDefaultFractionDigits());
        String plain = amount.stripTrailingZeros().scale() <= 0 ? amount.toBigInteger().toString()
                : amount.toPlainString();
        return "TWD".equals(currency) ? "NT$" + plain : currency + " " + plain;
    }
}
