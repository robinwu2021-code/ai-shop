package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.dto.ServiceSubmissionVO;
import ai.neargo.shop.beauty.dto.SubmitServicesReq;
import ai.neargo.shop.beauty.dto.WorkOrderVO;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.TradeState;
import ai.neargo.shop.beauty.service.ServiceSubmissionService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.context.ApplicationContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * 工单送审的受理规则：权限与父链、请求键永久归属、追加项目、并发（真实 MySQL，零售是受控假端口）。
 * 建单之后的交易进度、取消、退款见 {@link StoreSaleCheckoutIT}。
 */
class ServiceSubmissionIT extends StoreSaleFixture {
    private record RaceResult(int index, ServiceSubmissionVO receipt, BizException failure) {}

    private ServiceSubmissionVO send(ApplicationContext context, String workOrder, SubmitServicesReq request,
            String key) {
        return context.getBean(ServiceSubmissionService.class).submitForWorkOrder("E", "S", "A", workOrder, request,
                key);
    }

    /** 送审时现加一项（同 SKU 一件），不带已有任务。 */
    private SubmitServicesReq addition(WorkOrderVO root, String clientLineRef) {
        String definition = sql.queryForObject("SELECT definition_version_no FROM bty_service_task LIMIT 1",
                String.class);
        return new SubmitServicesReq(0, root.scopeRevision(), List.of(),
                List.of(new SubmitServicesReq.AddedItem(clientLineRef, "SKU", definition, 1)),
                storeSale(root, 0, root.taskNos().getFirst()).source());
    }

    private static void rejected(ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOf(BizException.class);
    }

    private void nothingSubmitted() {
        assertThat(creates).isEmpty();
        assertThat(count("SELECT COUNT(*) FROM bty_service_submission WHERE action='STORE_SALE'")).isZero();
        assertThat(count("SELECT COUNT(*) FROM bty_trade_binding")).isZero();
    }

    @Test
    void openDraftDoesNotPurchaseAndExplicitSelectionIsExact() {
        business().run(context -> {
            var root = open(context, 3, "OPEN");
            nothingSubmitted();

            var result = submit(context, root, "KEY", root.taskNos().get(1));
            assertThat(result.tasks()).singleElement().satisfies(task ->
                    assertThat(task.taskNo()).isEqualTo(root.taskNos().get(1)));
            assertThat(creates).singleElement().satisfies(command -> assertThat(command.lines()).singleElement()
                    .satisfies(line -> assertThat(line.quantity()).isOne()));
            assertThat(count("SELECT COUNT(*) FROM bty_service_task WHERE binding_revision=1")).isOne();
        });
    }

    @Test
    void sameKeyUnderAnotherIdentityIsNotAReplay() {
        business().run(context -> {
            var root = open(context, 1, "OPEN");
            String task = root.taskNos().getFirst();
            submit(context, root, "KEY", task);
            // 同一个编号换了身份域：不是原请求的重放，任务已被占用，拒绝
            login(LoginUser.merchantByUser("A", "another namespace"));
            rejected(() -> submit(context, root, "KEY", task));
            assertThat(creates).hasSize(1);
        });
    }

    @Test
    void currentGrantAndFullParentChainAreRequired() {
        business().run(context -> {
            var root = open(context, 1, "OPEN");
            String task = root.taskNos().getFirst();
            sourceAllowed = false;
            rejected(() -> submit(context, root, "KEY", task));
            sourceAllowed = true;
            for (var table : List.of("bty_work_order", "bty_service_task")) {
                sql.update("UPDATE " + table + " SET deleted=1");
                rejected(() -> submit(context, root, "KEY", task));
                sql.update("UPDATE " + table + " SET deleted=0");
            }
            sql.update("UPDATE bty_reception_operation SET store_no='OTHER'");
            rejected(() -> submit(context, root, "KEY", task));
            sql.update("UPDATE bty_reception_operation SET store_no='S'");
            nothingSubmitted();

            assertThat(submit(context, root, "KEY", task).tradeState()).isEqualTo(TradeState.AWAITING_PAYMENT);
        });
    }

    @Test
    void immutableDefinitionAndOriginalDraftParentsAreRequired() {
        business().run(context -> {
            var root = open(context, 1, "OPEN");
            String task = root.taskNos().getFirst();
            sql.update("UPDATE prd_service_definition SET store_no='OTHER'");
            rejected(() -> submit(context, root, "KEY", task));
            sql.update("UPDATE prd_service_definition SET store_no='S'");
            String identity = sql.queryForObject("SELECT identity_kind FROM bty_work_order", String.class);
            sql.update("UPDATE bty_work_order SET identity_kind=NULL"); // 没有上下文
            rejected(() -> submit(context, root, "KEY", task));
            sql.update("UPDATE bty_work_order SET identity_kind=?", identity);
            sql.update("UPDATE bty_service_submission SET frozen_command=JSON_SET(frozen_command,'$.scopeHash',?)"
                    + " WHERE action='OPEN'", "f".repeat(64));
            rejected(() -> submit(context, root, "KEY", task));
            nothingSubmitted();
        });
    }

    @Test
    void addedScopePreservesOriginalAndBindsOnlyTheAddedTask() {
        business().run(context -> {
            var root = open(context, 1, "OPEN");
            String original = sql.queryForObject("SELECT frozen_scope FROM bty_work_order", String.class);
            var request = addition(root, "ADD");
            var added = send(context, root.workOrderNo(), request, "ADD");

            assertThat(added.originalScopeRevision()).isOne();
            assertThat(added.targetScopeRevision()).isEqualTo(2);
            assertThat(added.tradeState()).isEqualTo(TradeState.AWAITING_PAYMENT);
            assertThat(added.tasks()).singleElement().satisfies(task ->
                    assertThat(root.taskNos()).doesNotContain(task.taskNo()));
            assertThat(sql.queryForObject("SELECT frozen_scope FROM bty_work_order", String.class))
                    .isEqualTo(original);
            assertThat(sql.queryForObject("SELECT scope_revision FROM bty_work_order", Long.class)).isEqualTo(2);
            assertThat(count("SELECT COUNT(*) FROM bty_service_task")).isEqualTo(2);
            assertThat(count("SELECT binding_revision FROM bty_service_task WHERE task_no=?",
                    root.taskNos().getFirst())).isZero();

            assertThat(send(context, root.workOrderNo(), request, "ADD").submissionNo())
                    .isEqualTo(added.submissionNo());
            assertThat(creates).hasSize(1);
            assertThat(count("SELECT COUNT(*) FROM bty_service_task")).isEqualTo(2);
        });
    }

    @Test
    void sameEndpointKeyCannotChangeFromSelectionToAddition() {
        business().run(context -> {
            var root = open(context, 1, "OPEN");
            submit(context, root, "PERMANENT", root.taskNos().getFirst());
            rejected(() -> send(context, root.workOrderNo(), addition(root, "NEW"), "PERMANENT"));
            assertThat(creates).hasSize(1);
            assertThat(count("SELECT COUNT(*) FROM bty_service_task")).isOne();
        });
    }

    @Test
    void sameEndpointKeyAcrossWorkOrdersCannotChangeTarget() {
        business().run(context -> {
            var first = open(context, 1, "FIRST");
            var second = open(context, 1, "SECOND");
            submit(context, first, "KEY", first.taskNos().getFirst());
            rejected(() -> submit(context, second, "KEY", second.taskNos().getFirst()));
            assertThat(creates).hasSize(1);
        });
    }

    @Test
    void callerTransactionNeverReachesRetail() {
        business().run(context -> {
            var root = open(context, 1, "OPEN");
            var tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
            assertThatThrownBy(() -> tx.execute(status ->
                    submit(context, root, "KEY", root.taskNos().getFirst())))
                    .isInstanceOf(IllegalStateException.class);
            nothingSubmitted();
        });
    }

    @Test
    void sameTaskDifferentKeysCannotCreateTwoAllocations() {
        business().run(context -> {
            var root = open(context, 1, "OPEN");
            var request = storeSale(root, 0, root.taskNos().getFirst());
            var results = race(context, root, List.of(request, request), List.of("ONE", "TWO"), -1);
            assertThat(results).filteredOn(result -> result.failure() == null).hasSize(1);
            assertThat(results).filteredOn(result -> result.failure() != null).singleElement()
                    .satisfies(result -> assertThat(result.failure().errorCode()).isEqualTo(ErrorCode.CONFLICT));
            assertThat(retail).hasSize(1);
            assertThat(count("SELECT COUNT(*) FROM bty_trade_binding")).isOne();
            assertThat(count("SELECT COUNT(*) FROM bty_source_allocation_guard WHERE allocated_qty=1")).isOne();
        });
    }

    /** 同一请求键同时到两次：同内容只受理一单、两边拿同一回执；内容不同只有先受理的成立，赢的是谁都一样。 */
    @ParameterizedTest
    @CsvSource({"false,false,-1", "true,false,-1", "true,true,-1", "true,true,0", "true,true,1"})
    void concurrentSameEndpointKeyHasOneSubmission(boolean changed, boolean added, int first) {
        business().run(context -> {
            var root = open(context, 2, "OPEN");
            var submit = storeSale(root, 0, root.taskNos().getFirst());
            var other = added ? addition(root, "ADD")
                    : storeSale(root, 0, changed ? root.taskNos().getLast() : root.taskNos().getFirst());
            var requests = List.of(submit, other);
            var results = race(context, root, requests, List.of("RACING", "RACING"), first);

            var successes = results.stream().filter(result -> result.failure() == null).toList();
            var failures = results.stream().filter(result -> result.failure() != null).toList();
            assertThat(successes).hasSize(changed ? 1 : 2);
            assertThat(failures).hasSize(changed ? 1 : 0).allSatisfy(result ->
                    assertThat(result.failure().errorCode()).isEqualTo(ErrorCode.CONFLICT));
            var winner = successes.getFirst();
            if (first >= 0) assertThat(winner.index()).isEqualTo(first);
            assertThat(successes).allSatisfy(result -> assertThat(result.receipt().submissionNo())
                    .isEqualTo(winner.receipt().submissionNo()));

            // 零售按 clientOrderNo 只有一张单；一条送审行、一条绑定
            assertThat(retail).containsOnlyKeys(winner.receipt().submissionNo());
            assertThat(count("SELECT COUNT(*) FROM bty_service_submission WHERE action='STORE_SALE'")).isOne();
            assertThat(count("SELECT COUNT(*) FROM bty_trade_binding")).isOne();
            boolean addWon = !requests.get(winner.index()).additions().isEmpty();
            assertThat(count("SELECT COUNT(*) FROM bty_service_task")).isEqualTo(addWon ? 3 : 2);

            // 赢家重放拿回当前投影，输家的内容再来仍是冲突；都不再建单
            int before = creates.size();
            var replay = send(context, root.workOrderNo(), requests.get(winner.index()), "RACING");
            assertThat(replay).isEqualTo(context.getBean(ServiceSubmissionService.class)
                    .getSubmission("E", "S", "A", winner.receipt().submissionNo()));
            if (changed) {
                rejected(() -> send(context, root.workOrderNo(), requests.get(failures.getFirst().index()), "RACING"));
            }
            assertThat(creates).hasSize(before);
        });
    }

    /** 两个请求都过了权限再一起往下走；{@code first >= 0} 时另一个等它做完。 */
    private List<RaceResult> race(ApplicationContext context, WorkOrderVO root, List<SubmitServicesReq> requests,
            List<String> keys, int first) throws Exception {
        var arrived = new CountDownLatch(2);
        var finished = new CountDownLatch(1);
        var pending = new ThreadLocal<Integer>();
        submissionAuthorized = () -> {
            Integer index = pending.get();
            if (index == null) return;
            pending.remove();
            arrived.countDown();
            await(arrived);
            if (first >= 0 && index != first) await(finished);
        };
        try (var executor = Executors.newFixedThreadPool(2)) {
            var futures = List.of(0, 1).stream().map(index -> executor.submit(() -> {
                login(LoginUser.merchant("A", "operator"));
                pending.set(index);
                try {
                    return new RaceResult(index, send(context, root.workOrderNo(), requests.get(index),
                            keys.get(index)), null);
                } catch (BizException failure) {
                    return new RaceResult(index, null, failure);
                } finally {
                    if (index == first) finished.countDown();
                    SecurityContextHolder.clearContext();
                }
            })).toList();
            var results = new ArrayList<RaceResult>();
            for (var future : futures) results.add(future.get(25, TimeUnit.SECONDS));
            return results;
        } finally {
            submissionAuthorized = () -> {};
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(15, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new AssertionError(failure);
        }
    }
}
