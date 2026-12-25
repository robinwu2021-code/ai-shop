package ai.neargo.shop.observability;

import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.MDC;

/**
 * 请求号的接力（TDD-公共组件提取 L2）：日志上下文（MDC）按线程存，换了线程就断，一次请求的日志从那里起就查不到了。
 *
 * <ul>
 *   <li>往线程池交任务：{@link #wrap}，把提交时的上下文带过去；</li>
 *   <li>进程内把消息交给后台线程：{@link #wrapRequest}，同上，没有请求号就生成一个；</li>
 *   <li>从中间件、发件箱表取来的消息：{@link #requestScope()}，没有请求号就生成一个。</li>
 * </ul>
 * 结束时都把线程复原成原来的样子，抛异常也一样，所以线程复用不会串号。
 *
 * <p>定时器、轮询不要包：它们不属于某一次请求，包了会让启动它的那个请求的号一直挂在后台日志上。
 */
public final class MdcTasks {

    /** MDC 里请求号的键；日志格式里的 {@code rid=%X{requestId}} 读的就是它。 */
    public static final String REQUEST_ID = "requestId";

    private MdcTasks() {
    }

    /** 关掉即恢复进入前的请求号；可嵌套，须在同一线程上关。 */
    public interface Scope extends AutoCloseable {
        @Override
        void close();
    }

    /** 带上<b>此刻</b>的上下文；在提交任务的线程上调，不能放到任务里面调。 */
    public static Runnable wrap(Runnable task) {
        Map<String, String> submitted = MDC.getCopyOfContextMap();
        return () -> {
            Map<String, String> previous = MDC.getCopyOfContextMap();
            replace(submitted);
            try {
                task.run();
            } finally {
                replace(previous);
            }
        };
    }

    /** 同 {@link #wrap(Runnable)}，给有返回值的任务（{@code CompletableFuture.supplyAsync}）用。 */
    public static <T> Supplier<T> wrapSupplier(Supplier<T> task) {
        Map<String, String> submitted = MDC.getCopyOfContextMap();
        return () -> {
            Map<String, String> previous = MDC.getCopyOfContextMap();
            replace(submitted);
            try {
                return task.get();
            } finally {
                replace(previous);
            }
        };
    }

    /** 进程内的消费入口：带上提交时的上下文，提交时没有请求号（如启动补扫）就生成一个。 */
    public static Runnable wrapRequest(Runnable task) {
        return wrap(() -> {
            try (var ignored = requestScope()) {
                task.run();
            }
        });
    }

    /** 消费入口：线程上已有请求号就沿用，没有就生成一个。 */
    public static Scope requestScope() {
        String current = MDC.get(REQUEST_ID);
        return requestScope(current == null ? newRequestId() : current);
    }

    /** 以指定的请求号处理一段。 */
    public static Scope requestScope(String requestId) {
        String previous = MDC.get(REQUEST_ID);
        MDC.put(REQUEST_ID, requestId);
        return () -> {
            if (previous == null) {
                MDC.remove(REQUEST_ID);
            } else {
                MDC.put(REQUEST_ID, previous);
            }
        };
    }

    public static String newRequestId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private static void replace(Map<String, String> context) {
        if (context == null) {
            MDC.clear();
        } else {
            MDC.setContextMap(context);
        }
    }
}
