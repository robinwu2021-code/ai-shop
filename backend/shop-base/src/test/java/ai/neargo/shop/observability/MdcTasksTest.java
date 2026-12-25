package ai.neargo.shop.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

/** 单线程池：前后两个任务必在同一条线程上，串号就看得见。 */
@DisplayName("请求号跨线程接力")
class MdcTasksTest {

    private final ExecutorService pool = Executors.newSingleThreadExecutor();

    @AfterEach
    void cleanup() {
        pool.shutdownNow();
        MDC.clear();
    }

    private String onPool() throws Exception {
        return pool.submit(() -> MDC.get(MdcTasks.REQUEST_ID)).get();
    }

    private String ridSeenBy(java.util.function.UnaryOperator<Runnable> wrapper) throws Exception {
        String[] seen = new String[1];
        pool.submit(wrapper.apply(() -> seen[0] = MDC.get(MdcTasks.REQUEST_ID))).get();
        return seen[0];
    }

    @Test
    @DisplayName("任务里是提交时的请求号，提交之后再改不影响它")
    void carriesTheSubmittedId() throws Exception {
        MDC.put(MdcTasks.REQUEST_ID, "r1");
        Runnable[] task = new Runnable[1];
        String[] seen = new String[1];
        task[0] = MdcTasks.wrap(() -> seen[0] = MDC.get(MdcTasks.REQUEST_ID));
        MDC.put(MdcTasks.REQUEST_ID, "r2");
        pool.submit(task[0]).get();
        assertThat(seen[0]).isEqualTo("r1");
        assertThat(CompletableFuture.supplyAsync(
                MdcTasks.wrapSupplier(() -> MDC.get(MdcTasks.REQUEST_ID)), pool).get()).isEqualTo("r2");
    }

    @Test
    @DisplayName("同一线程连着跑两个任务不串号；后一个没有请求号就是没有")
    void doesNotLeakToTheNextTask() throws Exception {
        MDC.put(MdcTasks.REQUEST_ID, "r1");
        assertThat(ridSeenBy(MdcTasks::wrap)).isEqualTo("r1");
        assertThat(onPool()).isNull();
        MDC.clear();
        pool.submit(() -> MDC.put(MdcTasks.REQUEST_ID, "stale")).get();
        assertThat(ridSeenBy(MdcTasks::wrap)).as("线程上的旧号不能冒充这次的").isNull();
    }

    @Test
    @DisplayName("执行完、抛异常后都复原成线程原来的内容，不是清空")
    void restoresThePreviousContextEvenOnFailure() throws Exception {
        pool.submit(() -> MDC.put(MdcTasks.REQUEST_ID, "own")).get();
        MDC.put(MdcTasks.REQUEST_ID, "r1");
        ridSeenBy(MdcTasks::wrap);
        assertThat(onPool()).isEqualTo("own");
        Runnable failing = MdcTasks.wrap(() -> {
            throw new IllegalStateException("x");
        });
        assertThatThrownBy(() -> pool.submit(failing).get()).hasRootCauseMessage("x");
        assertThat(onPool()).isEqualTo("own");
    }

    @Test
    @DisplayName("消费入口：有就沿用，没有就生成；用完不留在线程上，抛异常也一样")
    void consumptionEntryReusesOrGenerates() throws Exception {
        assertThat(ridSeenBy(MdcTasks::wrapRequest)).matches("[0-9a-f]{32}");
        assertThat(onPool()).isNull();
        MDC.put(MdcTasks.REQUEST_ID, "r1");
        assertThat(ridSeenBy(MdcTasks::wrapRequest)).isEqualTo("r1");
        MDC.clear();
        assertThatThrownBy(() -> {
            try (var ignored = MdcTasks.requestScope()) {
                assertThat(MDC.get(MdcTasks.REQUEST_ID)).isNotNull();
                throw new IllegalStateException("x");
            }
        }).hasMessage("x");
        assertThat(MDC.get(MdcTasks.REQUEST_ID)).isNull();
    }
}
