package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.spi.platform.AuditLogPort;

import org.springframework.beans.factory.ObjectProvider;

import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 店里的关键动作写进平台审计（TDD-美业关键动作审计与金额权限）。在做成这件事的那个事务里、过了重放判断之后调：平台在提交后才写，
 * 回滚的、重发的都不会多记。操作人由平台从当前登录取。独立部署的美业没有这个口子，不记。
 */
public final class BeautyAudit {
    /** 动作码；{@code critical} 是运营端能筛出来的高危动作。 */
    enum Action {
        APPOINTMENT_CREATE("代客預約", false),
        APPOINTMENT_CHANGE("代客改約", false),
        APPOINTMENT_CANCEL("代客取消預約", false),
        APPOINTMENT_CUSTOMER("預約補登記顧客", false),
        APPOINTMENT_CHECK_IN("代客簽到", false),
        RECEPTION_EXCEPTION_RESOLVE("了結接待異常", false),
        APPOINTMENT_NO_SHOW("記爽約", false),
        GUEST_CLAIM("散客認成會員", true),
        ALLERGY_SAVE("改過敏提醒", false),
        ALLERGY_DELETE("刪除過敏提醒", false),
        TASK_ASSIGN("換技師", false),
        TASK_STOP("提前結束", false),
        TASK_EXTEND("改預計結束時間", false),
        WORK_ORDER_ADD_ITEM("加項", false),
        WORK_ORDER_ITEM_CONFIRM("代顧客確認加項", false),
        WORK_ORDER_PASS_ISSUE("出示付款碼", false),
        WORK_ORDER_PASS_REVOKE("收回付款碼", false),
        WORK_ORDER_GOODS("改商品件數", false),
        WORK_ORDER_CANCEL("撤單", true),
        WORK_ORDER_CLOSE("關單", false),
        CHECKOUT_ABANDON("取消建不成單的結帳", false),
        CHECKOUT_REPRICE("結帳改價", true),
        AFTERSALE_APPLY("申請售後", false),
        AFTERSALE_APPROVE("批准售後", true),
        AFTERSALE_REJECT("不批准售後", false),
        AFTERSALE_RETRY("售後再退一次", true),
        AFTERSALE_REDO_SCHEDULE("安排補做", false),
        AFTERSALE_REDO_DONE("售後已補做", false),
        AFTERSALE_CLOSE("售後不再處理", true);

        private final String label;
        private final boolean critical;

        Action(String label, boolean critical) {
            this.label = label;
            this.critical = critical;
        }

        String code() {
            return "BEAUTY_" + name();
        }
    }

    /** 店里能查到的动作：美业自己记的全部。 */
    static final Set<String> CODES = Arrays.stream(Action.values()).map(Action::code)
            .collect(Collectors.toUnmodifiableSet());
    /** 审计对象以外，还能按快照里的这几个号查。 */
    private static final List<String> REF_KEYS = List.of("workOrderNo", "appointmentNo", "aftersaleNo");

    private final ObjectProvider<AuditLogPort> logs;
    private final ObjectMapper json;

    public BeautyAudit(ObjectProvider<AuditLogPort> logs, ObjectMapper json) {
        this.logs = logs;
        this.json = json;
    }

    /**
     * @param target 服务单号；还没有服务单的用预约号
     * @param reason 店里填的原因，没有传空
     * @param facts  快照，只放编号、金额、时刻，不放姓名电话；空值不写
     */
    void record(Action action, String entityNo, String storeNo, String target, String reason, Map<String, ?> facts) {
        var log = logs.getIfAvailable();
        if (log == null) return;
        var after = new LinkedHashMap<String, Object>();
        after.put("entityNo", entityNo);
        after.put("storeNo", storeNo);
        facts.forEach((key, value) -> {
            if (value != null) after.put(key, value);
        });
        log.record(action.code(), target, Stream.of(action.label, reason).filter(text -> text != null
                && !text.isBlank()).collect(Collectors.joining("：")), action.critical, null,
                json.writeValueAsString(after));
    }

    /**
     * 本店的记录，从新到旧（TDD-店内操作记录查询）。
     *
     * @param action 只看这个动作；为空看全部
     * @param refNo 只看这个号；为空不筛
     */
    PageData<AuditLogPort.StoreEntry> page(String entityNo, String storeNo, String action, String refNo, Instant from,
            Instant to, int page, int size) {
        return logs.getObject().storePage(new AuditLogPort.StoreQuery(entityNo, storeNo,
                action == null ? List.copyOf(CODES) : List.of(action), refNo, REF_KEYS, from, to, page, size));
    }

    /** 可以有空值的快照：键、值依次写。 */
    static Map<String, Object> facts(Object... pairs) {
        var facts = new LinkedHashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) facts.put((String) pairs[i], pairs[i + 1]);
        return facts;
    }
}
