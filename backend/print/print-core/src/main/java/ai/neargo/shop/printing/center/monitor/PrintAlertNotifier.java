package ai.neargo.shop.printing.center.monitor;

import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.print.api.*;
import ai.neargo.shop.print.core.persistence.entity.PrnRequest;
import ai.neargo.shop.print.core.persistence.entity.PrnScenePolicy;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.RequestMapper;
import ai.neargo.shop.printing.center.support.PrintJsonCodec;
import ai.neargo.shop.printing.center.support.PrintSupport;
import ai.neargo.shop.print.core.persistence.entity.PrnJob;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;

/**
 * 告警通知（Pocket《05》6.4、第十五节 R5）：不建告警表，在状态变化处发 {@link PrintAlertRaised}／{@link PrintAlertCleared}。
 * 告警键＝类型＋":"＋对象号，与 {@code GET /biz/print/monitor/alerts} 算出来的键一致。
 */
@Component
public class PrintAlertNotifier {
    /** 进入即告警的任务状态。 */
    public static final Set<String> JOB_ALERT_STATES = Set.of("FAILED", "UNKNOWN", "STALE");

    private final OutboxEventBus events;
    private final RequestMapper requests;
    private final PrintJsonCodec json;

    public PrintAlertNotifier(OutboxEventBus e, RequestMapper r, PrintJsonCodec c) {
        events = e;
        requests = r;
        json = c;
    }

    public static String key(String type, String targetNo) {
        return type + ":" + targetNo;
    }

    /** 任务状态变化：进入失败／未知／过期发告警，从这些状态走到完成发解除。 */
    public void jobChanged(PrintScope scope, PrnJob job, String before) {
        String after = job.getDeliveryStage();
        if (after.equals(before)) return;
        if (JOB_ALERT_STATES.contains(after))
            raised(scope, "JOB_" + after, "JOB", job.getJobNo(), job.getRequestNo());
        else if (before != null && JOB_ALERT_STATES.contains(before) && "COMPLETED".equals(after))
            cleared(scope, "JOB_" + before, "JOB", job.getJobNo(), job.getRequestNo());
    }

    /** 失败任务已处置（补打覆盖或确认放弃）。 */
    public void jobResolved(PrintScope scope, PrnJob job) {
        if (JOB_ALERT_STATES.contains(job.getDeliveryStage()))
            cleared(scope, "JOB_" + job.getDeliveryStage(), "JOB", job.getJobNo(), job.getRequestNo());
    }

    public void requestBlocked(PrintScope scope, String requestNo) {
        raised(scope, "REQUEST_BLOCKED", "REQUEST", requestNo, requestNo);
    }

    public void requestUnblocked(PrintScope scope, String requestNo) {
        cleared(scope, "REQUEST_BLOCKED", "REQUEST", requestNo, requestNo);
    }

    private void raised(PrintScope scope, String type, String targetType, String targetNo, String requestNo) {
        events.publish(
                new PrintAlertRaised(
                        scope, key(type, targetNo), type, targetType, targetNo, policy(scope, requestNo)));
    }

    private void cleared(PrintScope scope, String type, String targetType, String targetNo, String requestNo) {
        events.publish(
                new PrintAlertCleared(scope, key(type, targetNo), targetType, targetNo, policy(scope, requestNo)));
    }

    /** 通知设置取请求上冻结的场景策略。 */
    private FrozenJson policy(PrintScope scope, String requestNo) {
        if (requestNo == null) return json.freeze(Map.of());
        var r = requests.selectOne(PrintSupport.<PrnRequest>scoped(scope).eq("request_no", requestNo));
        if (r == null || r.getPolicySnapshot() == null) return json.freeze(Map.of());
        var p = json.read(r.getPolicySnapshot(), PrnScenePolicy.class);
        return json.freeze(p.getNotificationPolicy() == null ? "{}" : p.getNotificationPolicy());
    }
}
