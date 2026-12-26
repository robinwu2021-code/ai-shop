package ai.neargo.shop.trade.order.transition.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.spi.trade.StatusNote;
import ai.neargo.shop.trade.entity.OrdStatusLog;
import ai.neargo.shop.trade.order.mapper.OrderStatusLogMapper;
import ai.neargo.shop.trade.order.statemachine.Actor;
import ai.neargo.shop.trade.order.transition.TransitionLog;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.util.Map;

/** {@link TransitionLog} 写 ord_status_log（V402 扩列后的形状）。 */
public class StatusLogStore implements TransitionLog {

    /** {@code label} 的列宽 */
    public static final int LABEL_WIDTH = 64;
    private static final String TENANT = "MAIN";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TypeReference<Map<String, String>> PARAMS = new TypeReference<>() {
    };
    private final OrderStatusLogMapper mapper;

    public StatusLogStore(OrderStatusLogMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public void append(Entry e) {
        OrdStatusLog row = row(e.anchorNo() == null ? e.no() : e.anchorNo(), e.to(), e.note(),
                operatorType(e.actor()), e.operatorNo());
        row.setAggregateType(e.aggregate().name());
        row.setAggregateNo(e.no());
        row.setEvent(e.event());
        row.setFromStatus(e.from());
        DataScopeContext.executeWithoutScope(() -> mapper.insert(row));
    }

    /**
     * 操作纪录唯一的造行处：主代码别处不许自己造（{@code StatusLogStoreTest} 守着），代号因此不会漏写。
     * 不经状态机的留痕从这里拿一行，再补自己的事件名等。店里的人做的，操作人在这里统一成员工号（{@link StatusLogOperators}）。
     */
    public static OrdStatusLog row(String subOrderNo, String status, StatusNote note,
                                   String operatorType, String operatorNo) {
        OrdStatusLog row = new OrdStatusLog();
        row.setSubOrderNo(subOrderNo);
        row.setStatus(status);
        row.setLabel(note.label());
        row.setActionCode(note.action().name());
        row.setActionParams(note.params().isEmpty() ? null : JSON.writeValueAsString(note.params()));
        row.setOperatorType(operatorType);
        row.setOperatorNo(StatusLogOperators.resolve(operatorType, operatorNo));
        row.setAt(System.currentTimeMillis());
        row.setTenantNo(TENANT);
        row.setCreatedAt(LocalDateTime.now());
        return row;
    }

    /** 读回 {@code action_params}；没有参数的、加代号之前的旧行都是空的 */
    public static Map<String, String> params(String actionParams) {
        return actionParams == null ? Map.of() : JSON.readValue(actionParams, PARAMS);
    }

    /** 沿用老流水的执行者取值：买家记 USER，通道回调记 SYSTEM（老数据没有 CHANNEL） */
    static String operatorType(Actor actor) {
        return switch (actor) {
            case BUYER -> OrdStatusLog.BY_USER;
            case MERCHANT -> OrdStatusLog.BY_MERCHANT;
            case PLATFORM -> OrdStatusLog.BY_PLATFORM;
            case SYSTEM, CHANNEL -> OrdStatusLog.BY_SYSTEM;
        };
    }
}
