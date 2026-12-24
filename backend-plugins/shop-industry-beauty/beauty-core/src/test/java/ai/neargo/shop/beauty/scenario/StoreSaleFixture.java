package ai.neargo.shop.beauty.scenario;


import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.MyAppointmentVO;
import ai.neargo.shop.beauty.dto.CompleteServiceStepReq;
import ai.neargo.shop.beauty.dto.ServiceTaskActionReq;
import ai.neargo.shop.beauty.service.ServiceTaskWorkflowService;
import ai.neargo.shop.spi.personnel.PersonnelOperatorFactsPort;
import java.sql.Statement;
import java.time.Instant;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.TriggerType;
import ai.neargo.shop.beauty.dto.ServiceSubmissionVO;
import ai.neargo.shop.beauty.dto.SubmitServicesReq;
import ai.neargo.shop.beauty.dto.WorkOrderVO;
import ai.neargo.shop.beauty.job.BeautyStoreOrderEventConsumer;
import ai.neargo.shop.beauty.job.BeautyStoreSaleRecoveryJob;
import ai.neargo.shop.beauty.service.ServiceSubmissionService;
import ai.neargo.shop.beauty.service.impl.ServiceAftersaleServiceImpl;
import ai.neargo.shop.beauty.service.impl.StoreSaleCheckout;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.platform.AuditLogPort;
import ai.neargo.shop.spi.product.ServiceProductFactsPort;
import ai.neargo.shop.spi.product.StoreGoodsQuotePort;
import ai.neargo.shop.spi.trade.IndustryFulfillmentPort;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.View;
import ai.neargo.shop.beauty.dto.CounterCustomerRef;
import ai.neargo.shop.spi.trade.PricingCheckoutPort;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort;
import ai.neargo.shop.spi.trade.StoreOrderCollectionPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;

import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.SqlSessionFactory;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Proxy;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** 工单送审到零售门店订单的场景：零售是受控的假端口，按 {@code clientOrderNo} 只建一张、再送回原单，与真实门店订单同一幂等语义。 */
abstract class StoreSaleFixture extends SourceFixture {
    final Map<String, View> retail = new ConcurrentHashMap<>();
    final List<IndustryStoreOrderPort.CreateCommand> creates = new CopyOnWriteArrayList<>();
    final List<IndustryStoreOrderPort.CreateCommand> quotes = new CopyOnWriteArrayList<>();
    final AtomicInteger numbers = new AtomicInteger();
    final List<String> cancels = new CopyOnWriteArrayList<>();
    RuntimeException rejectWith;
    /** 当前登录账号关联的技师；没有关联时为 null。 */
    String linkedPersonnel = "P1";
    /** 向零售读单时先跑一下（开工前刷新期间权限变化等）。 */
    Runnable onRetailRead = () -> {};
    /** 向零售批量读单的次数。 */
    final AtomicInteger retailLists = new AtomicInteger();
    /** 门店价（最小货币单位）。 */
    volatile long storePrice = 1000;
    /** 本店在售的实物：SKU → 门店价。 */
    final Map<String, Long> goodsPrices = new ConcurrentHashMap<>(Map.of("CREAM", 300L, "MASK", 50L));
    /** 零售那边临时停售的商品 */
    final java.util.Set<String> pausedGoods = ConcurrentHashMap.newKeySet();
    /** 零售试算、按试算建单与记履约；默认没启用，走门店现价。 */
    PricedRetail pricedRetail;
    boolean loseResponse;
    /** 零售每次收到建单请求先跑它（停在路上、换答复）。 */
    volatile Consumer<IndustryStoreOrderPort.CreateCommand> onCreate = command -> {};
    /** 零售写不进库的内容：每次都报错，不是业务拒绝。 */
    volatile Predicate<IndustryStoreOrderPort.CreateCommand> unbuildable = command -> false;
    /** 零售拒绝取消（收款尝试进行中，R10）。 */
    boolean refuseCancel;
    /** 零售取消时抛它：别的拒绝，或没有应答。 */
    RuntimeException cancelFailure;
    /** 零售付款链接：同一 requestKey 回同一条。 */
    final List<StoreOrderCollectionPort.LinkCommand> linkCalls = new CopyOnWriteArrayList<>();
    final Map<String, StoreOrderCollectionPort.Link> links = new ConcurrentHashMap<>();
    /** 写进平台审计的：动作码|对象|说明，高危的末尾带 |!。 */
    final List<String> audits = new CopyOnWriteArrayList<>();
    /** 按门店现价建的单各行已退几份：门店订单号|行标识 → 份数。 */
    final Map<String, Integer> refundedPieces = new ConcurrentHashMap<>();
    /** 向零售查各行已退份数时抛它（零售暂时查不到）。 */
    RuntimeException refundLookupFailure;

    @Override
    ApplicationContextRunner business() {
        var context = new AtomicReference<ApplicationContext>();
        pricedRetail = new PricedRetail(retail, () -> "SO" + numbers.incrementAndGet(),
                () -> context.get().getBean(PricingSourceFactsPort.class), receptionClock, this::outside);
        return super.business()
                .withInitializer(context::set)
                .withBean(AuditLogPort.class, () -> (AuditLogPort) Proxy.newProxyInstance(
                        AuditLogPort.class.getClassLoader(), new Class<?>[] {AuditLogPort.class},
                        (proxy, method, args) -> {
                            if (args.length != 6) throw new AssertionError(method.getName());
                            audits.add(args[0] + "|" + args[1] + "|" + args[2] + ((boolean) args[3] ? "|!" : ""));
                            return null;
                        }))
                .withBean(PricingCheckoutPort.class, () -> only(PricingCheckoutPort.class, pricedRetail))
                .withBean(IndustryOrderPort.class, () -> only(IndustryOrderPort.class, pricedRetail))
                .withBean(IndustryFulfillmentPort.class, () -> only(IndustryFulfillmentPort.class, pricedRetail))
                .withBean(IndustryStoreOrderPort.class, this::storeOrders)
                .withBean(IndustryOrderRefundPort.class, this::refundPort)
                .withBean(StoreOrderCollectionPort.class, () -> command -> {
                    outside();
                    linkCalls.add(command);
                    return links.computeIfAbsent(command.requestKey(), key -> new StoreOrderCollectionPort.Link(
                            command.storeOrderNo(), "PO" + (links.size() + 1), "https://pay.example/c/" + links.size(),
                            java.time.OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(command.expireMinutes())));
                })
                .withBean(ServiceProductFactsPort.class, () -> (entity, store, sku) -> {
                    outside();
                    return new ServiceProductFactsPort.Fact(entity, store, sku, "G", storePrice, 17, 7L, 0L);
                })
                .withBean(StoreGoodsQuotePort.class, () -> (entity, store, sku) -> {
                    outside();
                    if (!goodsPrices.containsKey(sku)) throw BizException.of(ErrorCode.NOT_FOUND);
                    return new StoreGoodsQuotePort.Quote(sku, "G-" + sku, "名-" + sku, goodsPrices.get(sku),
                            pausedGoods.contains(sku));
                })
                .withBean(MerchantQueryPort.class, () -> (MerchantQueryPort) Proxy.newProxyInstance(
                        MerchantQueryPort.class.getClassLoader(), new Class<?>[] {MerchantQueryPort.class},
                        (proxy, method, args) -> {
                            if (!"marketOf".equals(method.getName())) throw new AssertionError(method.getName());
                            return "E".equals(args[0]) ? "TW" : null;
                        }))
                .withBean(MarketPort.class, () -> (MarketPort) Proxy.newProxyInstance(
                        MarketPort.class.getClassLoader(), new Class<?>[] {MarketPort.class},
                        (proxy, method, args) -> {
                            if (!"find".equals(method.getName())) throw new AssertionError(method.getName());
                            return Optional.of(new MarketPort.MarketBrief("TW", "台灣", "TWD", 0, "Asia/Taipei", 1, true))
                                    .filter(m -> m.market().equals(args[0]));
                        }));
    }

    /** 跑一段代码，数它在行业库上发了几条查询。 */
    static int queries(ApplicationContext context, Runnable body) {
        var counter = new QueryCounter();
        context.getBean(ModuleDataSources.INDUSTRY_SQL_SESSION_FACTORY, SqlSessionFactory.class).getConfiguration()
                .addInterceptor(counter);
        body.run();
        return counter.count.get();
    }

    @Intercepts(@Signature(type = StatementHandler.class, method = "query",
            args = {Statement.class, ResultHandler.class}))
    static final class QueryCounter implements Interceptor {
        final AtomicInteger count = new AtomicInteger();

        @Override
        public Object intercept(Invocation call) throws Throwable {
            count.incrementAndGet();
            return call.proceed();
        }
    }

    /** 假零售一个对象实现三个端口；登记成 bean 时各露一个，像真实零售那样按类型取得到唯一一个。 */
    private static <T> T only(Class<T> port, Object target) {
        return port.cast(Proxy.newProxyInstance(port.getClassLoader(), new Class<?>[] {port}, (proxy, method, args) -> {
            try {
                return method.invoke(target, args);
            } catch (java.lang.reflect.InvocationTargetException failure) {
                throw failure.getCause();
            }
        }));
    }

    /** 查各行实付与已退；退款由售后用例覆盖，别的用例调到就是错。 */
    IndustryOrderRefundPort refundPort() {
        return (IndustryOrderRefundPort) Proxy.newProxyInstance(IndustryOrderRefundPort.class.getClassLoader(),
                new Class<?>[] {IndustryOrderRefundPort.class}, (proxy, method, args) -> {
                    if (!"items".equals(method.getName())) throw new AssertionError(method.getName());
                    outside();
                    if (refundLookupFailure != null) throw refundLookupFailure;
                    return refundItems((String) args[2]);
                });
    }

    List<IndustryOrderRefundPort.Item> refundItems(String order) {
        var priced = pricedRetail.refundItems(order);
        if (priced != null) return priced;
        var lines = creates.stream().filter(command -> retail.get(command.clientOrderNo()).storeOrderNo().equals(order))
                .findFirst().orElseThrow().lines();
        return java.util.stream.IntStream.range(0, lines.size()).mapToObj(at -> {
            var line = lines.get(at);
            int refunded = refundedPieces.getOrDefault(order + "|" + line.sourceBatchNo(), 0);
            return new IndustryOrderRefundPort.Item(at + 1, line.sourceBatchNo(), null, line.skuNo(), line.quantity(),
                    refunded, line.amountMinor(), line.amountMinor() / line.quantity() * refunded);
        }).toList();
    }

    IndustryStoreOrderPort storeOrders() {
        return new IndustryStoreOrderPort() {
            @Override
            public View create(CreateCommand command) {
                outside();
                creates.add(command);
                onCreate.accept(command);
                if (rejectWith != null) throw rejectWith;
                // 与真零售一样先按单号找，找到就送回原单，不看这次的内容
                if (!retail.containsKey(command.clientOrderNo())) {
                    // 真表 ord_item.source_batch_no 是 varchar(32)，超长建不了单
                    if (command.lines().stream().anyMatch(line -> line.sourceBatchNo() != null
                            && line.sourceBatchNo().length() > 32) || unbuildable.test(command))
                        throw new DataIntegrityViolationException("controlled: Data too long");
                }
                long total = command.lines().stream().mapToLong(Line::amountMinor).sum();
                var view = retail.computeIfAbsent(command.clientOrderNo(), client -> new View(
                        "SO" + numbers.incrementAndGet(), client, View.AWAITING_PAYMENT, command.currency(), total, 0));
                if (loseResponse) throw new UncheckedIOException(new IOException("controlled lost create response"));
                return view;
            }

            /** 整单减 100 的活动；改价按金额再减。 */
            @Override
            public Quote quote(CreateCommand command) {
                outside();
                quotes.add(command);
                long goods = command.lines().stream().mapToLong(Line::amountMinor).sum();
                var discounts = new java.util.ArrayList<Discount>();
                if (command.benefit() != null && !Benefit.NONE.equals(command.benefit().activityMode()))
                    discounts.add(new Discount("ACTIVITY", "A1", "滿減", 100));
                if (command.benefit() != null && command.benefit().manual() != null)
                    discounts.add(new Discount("MANUAL", null, command.benefit().manual().reason(),
                            command.benefit().manual().amountMinor()));
                return new Quote(goods, goods - discounts.stream().mapToLong(Discount::amountMinor).sum(), discounts);
            }

            @Override
            public View get(String entityNo, String storeNo, String storeOrderNo) {
                outside();
                onRetailRead.run();
                return retail.values().stream().filter(v -> v.storeOrderNo().equals(storeOrderNo)).findFirst()
                        .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
            }

            @Override
            public List<View> list(Collection<Ref> refs) {
                outside();
                retailLists.incrementAndGet();
                onRetailRead.run();
                return retail.values().stream()
                        .filter(v -> refs.contains(new Ref("E", "S", v.storeOrderNo()))).toList();
            }

            @Override
            public View cancel(String entityNo, String storeNo, String operatorNo, String storeOrderNo, String reason) {
                outside();
                cancels.add(reason);
                if (refuseCancel) throw BizException.of(ErrorCode.STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS);
                if (cancelFailure != null) throw cancelFailure;
                var order = get(entityNo, storeNo, storeOrderNo);
                var cancelled = new View(storeOrderNo, order.clientOrderNo(), View.CANCELLED, order.currency(),
                        order.totalMinor(), 0);
                retail.put(order.clientOrderNo(), cancelled);
                return cancelled;
            }
        };
    }

    SubmitServicesReq storeSale(WorkOrderVO root, long expectedRevision, String... taskNos) {
        return new SubmitServicesReq(expectedRevision, root.scopeRevision(),
                Arrays.stream(taskNos).map(task -> new SubmitServicesReq.TaskSelection(task, 0, 0)).toList(),
                List.of(),
                new SubmitServicesReq.SourceSelection(SubmitServicesReq.SourceSelection.STORE_SALE, null, null,
                        new CounterCustomerRef("USER", "M1", null, null)));
    }

    ServiceSubmissionVO submit(ApplicationContext context, WorkOrderVO root, String key, String... taskNos) {
        return context.getBean(ServiceSubmissionService.class)
                .submitForWorkOrder("E", "S", "A", root.workOrderNo(), storeSale(root, 0, taskNos), key);
    }

    int count(String query, Object... args) {
        return sql.queryForObject(query, Integer.class, args);
    }

    /** 按库里的当前版本组一次柜台送审（取消、退款之后任务版本与绑定版本都变了）。 */
    ServiceSubmissionVO resubmit(ApplicationContext context, String workOrderNo, String key, List<String> taskNos) {
        long revision = sql.queryForObject("SELECT version FROM bty_work_order WHERE work_order_no=?", Long.class,
                workOrderNo);
        long scope = sql.queryForObject("SELECT scope_revision FROM bty_work_order WHERE work_order_no=?", Long.class,
                workOrderNo);
        var selections = taskNos.stream().map(task -> new SubmitServicesReq.TaskSelection(task,
                sql.queryForObject("SELECT version FROM bty_service_task WHERE task_no=?", Long.class, task),
                sql.queryForObject("SELECT binding_revision FROM bty_service_task WHERE task_no=?", Long.class, task)))
                .toList();
        var req = new SubmitServicesReq(revision, scope, selections, List.of(),
                new SubmitServicesReq.SourceSelection(SubmitServicesReq.SourceSelection.STORE_SALE, null, null,
                        new CounterCustomerRef("USER", "M1", null, null)));
        return context.getBean(ServiceSubmissionService.class).submitForWorkOrder("E", "S", "A", workOrderNo, req,
                key);
    }

    /** 零售把这张单推到某个对外状态（付清、全额退款），已收按状态给。 */
    void retailMoves(String storeOrderNo, String status, long paidMinor) {
        retail.replaceAll((client, v) -> v.storeOrderNo().equals(storeOrderNo)
                ? new View(v.storeOrderNo(), client, status, v.currency(), v.totalMinor(), paidMinor) : v);
    }

    /** 零售在提交后发出的门店订单事件，经美业消费者收下（事务外，与 AfterCommit 通知同一形态）。 */
    void deliver(ApplicationContext context, String type, String storeOrderNo, String tail) {
        outside();
        var event = new SysOutbox();
        event.setEventType(type);
        event.setPayload("{\"storeOrderNo\":\"" + storeOrderNo + "\",\"payGroupNo\":\"G\",\"caller\":\"BEAUTY\","
                + "\"entityNo\":\"E\",\"storeNo\":\"S\"" + tail + "}");
        context.getBean(BeautyStoreOrderEventConsumer.class).consume(event);
    }

    /** 付款、退款事件都带的顾客与币种（{@code OrderEvents.StoreOrderPaid / StoreOrderRefunded}）。 */
    static final String BUYER = ",\"userNo\":\"USR1\",\"currency\":\"TWD\"";

    void paid(ApplicationContext context, String storeOrderNo, long amount) {
        retailMoves(storeOrderNo, View.PAID, amount);
        deliver(context, "STORE_ORDER_PAID", storeOrderNo, ",\"payAmount\":" + amount + ",\"payChannel\":\"CASH\"" + BUYER);
    }

    void refundedInFull(ApplicationContext context, String storeOrderNo, long amount) {
        retailMoves(storeOrderNo, View.REFUNDED, amount);
        deliver(context, "STORE_ORDER_REFUNDED", storeOrderNo, ",\"refundNo\":\"R1\",\"refundMinor\":" + amount
                + ",\"refundedMinorTotal\":" + amount + ",\"full\":true" + BUYER);
    }

    /** 零售按行退成了这项任务所在行的一份，还没通知。 */
    void retailRefundsPieceOf(String storeOrderNo, String task) {
        String line = sql.queryForObject("SELECT b.source_line_ref FROM bty_trade_binding b JOIN bty_service_task t"
                + " ON t.task_no=b.task_no AND t.binding_revision=b.binding_revision WHERE t.task_no=?", String.class,
                task);
        refundedPieces.merge(storeOrderNo + "|" + line, 1, Integer::sum);
    }

    /** 部分退款的通知；{@code amount} 是这张单收进来的合计，退款不减。 */
    void partRefundNotice(ApplicationContext context, String storeOrderNo, long amount) {
        retailMoves(storeOrderNo, View.PAID, amount);
        deliver(context, "STORE_ORDER_REFUNDED", storeOrderNo,
                ",\"refundNo\":\"R1\",\"refundMinor\":1000,\"refundedMinorTotal\":1000,\"full\":false" + BUYER);
    }

    String tradeState(String storeOrderNo) {
        return sql.queryForObject("SELECT trade_state FROM bty_service_submission WHERE store_order_no=?",
                String.class, storeOrderNo);
    }

    /** 让送审行看起来是 {@code age} 之前观察的（恢复任务按观察时刻挑到期的行，时刻一律 UTC）。 */
    void observedAgo(String submissionNo, java.time.Duration age) {
        sql.update("UPDATE bty_service_submission SET trade_observed_at=? WHERE submission_no=?",
                LocalDateTime.now(ZoneOffset.UTC).minus(age), submissionNo);
    }

    void runRecoveryJob(ApplicationContext context) {
        outside();
        new BeautyStoreSaleRecoveryJob(context.getBean(StoreSaleCheckout.class),
                context.getBean(ServiceAftersaleServiceImpl.class))
                .run(new JobInvocation("RUN", TriggerType.MANUAL, null, Map.of()));
    }

    /** 顾客 USR1 在 H5 预约 {@code qty} 项，选付款时点。 */
    MyAppointmentVO book(ApplicationContext context, int qty, String payTiming, String key) {
        return book(context, qty, payTiming, key, start);
    }

    MyAppointmentVO book(ApplicationContext context, int qty, String payTiming, String key,
            java.time.OffsetDateTime at) {
        return book(context, qty, payTiming, key, at, "P1");
    }

    /** 顾客到店付，指定技师。 */
    MyAppointmentVO bookWith(ApplicationContext context, String personnelNo, java.time.OffsetDateTime at, String key) {
        return book(context, 1, CreateMyAppointmentReq.AT_STORE, key, at, personnelNo);
    }

    long appointmentRevision(String appointmentNo) {
        return sql.queryForObject("SELECT version FROM bty_appointment WHERE appointment_no=?", Long.class,
                appointmentNo);
    }

    String appointmentStatus(String appointmentNo) {
        return sql.queryForObject("SELECT status FROM bty_appointment WHERE appointment_no=?", String.class,
                appointmentNo);
    }

    static void conflict(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, String detail) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class, failure -> {
            assertThat(failure.errorCode()).isEqualTo(ErrorCode.CONFLICT);
            assertThat(failure.args()).containsExactly(detail);
        });
    }

    /** 开工要的本人关联（技师 P1），与 {@code ServiceTaskStartGateIT} 同一受控夹具；只给要开工的用例加。 */
    ApplicationContextRunner withTechnician() {
        return business().withBean(PersonnelOperatorFactsPort.class, () -> query -> linkedPersonnel == null
                ? new PersonnelOperatorFactsPort.Observation(PersonnelOperatorFactsPort.LinkState.UNLINKED,
                        Instant.parse("2026-01-01T00:00:00Z"), null)
                : new PersonnelOperatorFactsPort.Observation(PersonnelOperatorFactsPort.LinkState.LINKED,
                        Instant.parse("2026-01-01T00:00:00Z"), new PersonnelOperatorFactsPort.OperatorPersonnelFact(
                                linkedPersonnel, "A" + linkedPersonnel, 1, 1, 1,
                                Instant.parse("2020-01-01T00:00:00Z"), null)));
    }

    String workOrderStatus(WorkOrderVO opened) {
        return sql.queryForObject("SELECT status FROM bty_work_order WHERE work_order_no=?", String.class,
                opened.workOrderNo());
    }

    long workOrderRevision(WorkOrderVO opened) {
        return sql.queryForObject("SELECT version FROM bty_work_order WHERE work_order_no=?", Long.class,
                opened.workOrderNo());
    }

    /** 预约里第 {@code n} 项（按服务先后）对应的任务。 */
    String taskAt(int n) {
        return sql.queryForList("SELECT t.task_no FROM bty_service_task t JOIN bty_appointment_item i"
                + " ON i.appointment_item_no=t.appointment_item_no ORDER BY i.id", String.class).get(n - 1);
    }

    String taskStatus(String task) {
        return sql.queryForObject("SELECT status FROM bty_service_task WHERE task_no=?", String.class, task);
    }

    String holdStatus() {
        return sql.queryForObject("SELECT status FROM rsv_booking", String.class);
    }

    ServiceTaskActionReq taskRevision(String task) {
        return new ServiceTaskActionReq(sql.queryForObject("SELECT version FROM bty_service_task WHERE task_no=?",
                Long.class, task));
    }

    /** 预约开始后 {@code minute} 分钟开工。 */
    void startAt(ApplicationContext context, String workOrderNo, String task, int minute) {
        login(LoginUser.merchant("A", "operator"));
        clockAt = start.toInstant().plusSeconds(minute * 60L);
        context.getBean(ServiceTaskWorkflowService.class).startTask("E", "S", "A", workOrderNo, task,
                taskRevision(task), "K-START-" + minute);
    }

    /** 预约开始后 {@code minute} 分钟做完唯一的步骤并完工。 */
    void finishAt(ApplicationContext context, String workOrderNo, String task, int minute) {
        clockAt = start.toInstant().plusSeconds(minute * 60L);
        var flow = context.getBean(ServiceTaskWorkflowService.class);
        String step = sql.queryForObject("SELECT step_no FROM bty_service_step WHERE task_no=?", String.class, task);
        flow.completeStep("E", "S", "A", workOrderNo, task,
                new CompleteServiceStepReq(step, taskRevision(task).expectedTaskRevision(), Map.of()),
                "K-STEP-" + minute);
        flow.completeTask("E", "S", "A", workOrderNo, task, taskRevision(task), "K-DONE-" + minute);
    }

    /** 时段容量账被改坏：占用引擎放时段时报错。 */
    void breakSlots() {
        sql.update("UPDATE rsv_resource_bucket SET held_qty=held_qty+100, confirmed_qty=confirmed_qty-100"
                + " WHERE confirmed_qty>0");
    }

    void repairSlots() {
        sql.update("UPDATE rsv_resource_bucket SET held_qty=held_qty-100, confirmed_qty=confirmed_qty+100"
                + " WHERE held_qty>=100");
    }

    /** 资源容量上还占着多少。 */
    int reserved() {
        return count("SELECT COALESCE(SUM(held_qty+confirmed_qty),0) FROM rsv_resource_bucket");
    }

    /** 还占着时段的单元按服务项数。 */
    int reservedUnits() {
        return count("SELECT COUNT(DISTINCT SUBSTRING_INDEX(source_line_ref,':',1)) FROM rsv_booking_unit"
                + " WHERE released_at IS NULL");
    }
}
