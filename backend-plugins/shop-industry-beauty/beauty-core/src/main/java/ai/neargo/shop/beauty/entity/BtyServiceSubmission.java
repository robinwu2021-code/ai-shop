package ai.neargo.shop.beauty.entity;

import ai.neargo.shop.beauty.dto.ServiceSubmissionVO;
import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.Getter;
import lombok.Setter;

/** 业务提交与跨域恢复意图；保存本域意图与引用，不复制外部资产权威。 */
@Getter
@Setter
@TableName("bty_service_submission")
public class BtyServiceSubmission extends BaseEntity {
    /** 状态：已收下，还没绑定（开单意图）。 */
    public static final String STATUS_RECEIVED = "RECEIVED";
    /** 状态：已绑定。零售门店订单送审（{@link Action#STORE_SALE}、{@link Action#APPOINTMENT_PREPAY}）插入即是它，交易进度只看 {@link #tradeState}。 */
    public static final String STATUS_BOUND = "BOUND";
    /** 状态：被拒（终态）。零售门店订单送审的行不写它，只在投影里由交易进度 {@link TradeState#REJECTED} 得出。 */
    public static final String STATUS_REJECTED = "REJECTED";

    /**
     * 走零售门店订单的送审动作（TDD-美业结账改走零售门店订单 R7），由交易进度 {@link TradeState} 推动。库里还有旧送审、
     * 旧开工原件与恢复请求的历史行（{@code SUBMIT_SOURCE}、{@code ADD_SOURCE}、{@code START}、{@code RECOVERY}），不再读写。
     */
    public static final class Action {
        /** 柜台送审：一次送审 = 一张零售门店订单。 */
        public static final String STORE_SALE = ServiceSubmissionVO.STORE_SALE;
        /** H5 预约线上付：预约即建门店订单，此时还没有工单；一个预约最多一行未取消的。 */
        public static final String APPOINTMENT_PREPAY = ServiceSubmissionVO.APPOINTMENT_PREPAY;
        /** 走零售门店订单的全部动作。 */
        public static final List<String> TRADE = List.of(STORE_SALE, APPOINTMENT_PREPAY);
        /** 同上，供注解 SQL 用：{@code action IN (${@...BtyServiceSubmission$Action@TRADE_SQL})}。 */
        public static final String TRADE_SQL = sqlList(TRADE);

        private Action() {}
    }

    /**
     * 送审行的交易进度（{@code trade_state}，零售订单的观察值；资金事实在零售）。只前进不后退，允许的前进见
     * {@link #canAdvance}；只有结果不明的再调一次零售时认领回 {@link #PLACING}（{@code beginPlacing}）。库表约束 {@code ck_bty_service_submission_trade} 与这里同一组取值。
     */
    public static final class TradeState {
        /** 已写送审行，事务外正在调零售建单；带着 {@code failure_code} 的是在收场。 */
        public static final String PLACING = "PLACING";
        /** 建单或查询结果不明（超时、5xx、连接失败），等恢复任务。 */
        public static final String UNKNOWN = "UNKNOWN";
        /** 零售确定性拒绝（价格不符、停业等），记 {@code failure_code}；终态，送审行不绑定。 */
        public static final String REJECTED = "REJECTED";
        /** 零售已建单、未付清。 */
        public static final String AWAITING_PAYMENT = "AWAITING_PAYMENT";
        /** 要取消，但零售这次没让取消（收款尝试进行中），恢复任务下一轮再取消；绑不上的未付单也走这里。 */
        public static final String CANCELLING = "CANCELLING";
        /** 已付清。 */
        public static final String PAID = "PAID";
        /** 零售订单已取消；终态。 */
        public static final String CANCELLED = "CANCELLED";
        /** 全额退款；终态。 */
        public static final String REFUNDED = "REFUNDED";

        /** 全部取值，与库表约束一致。 */
        public static final List<String> ALL =
                List.of(PLACING, UNKNOWN, REJECTED, AWAITING_PAYMENT, CANCELLING, PAID, CANCELLED, REFUNDED);
        /** 仍占着任务的进度：重叠检查、「一个预约最多一行未取消的」都按它算。 */
        public static final List<String> ACTIVE = List.of(PLACING, UNKNOWN, AWAITING_PAYMENT, CANCELLING, PAID);
        /** 同上，供注解 SQL 用：{@code trade_state IN (${@...BtyServiceSubmission$TradeState@ACTIVE_SQL})}。 */
        public static final String ACTIVE_SQL = sqlList(ACTIVE);

        /** 只前进：每个进度能去哪些进度。同值不算前进（观察值刷新用单独的更新）。 */
        private static final Map<String, Set<String>> FORWARD = Map.of(
                PLACING, Set.of(UNKNOWN, REJECTED, AWAITING_PAYMENT, CANCELLING, PAID, CANCELLED),
                UNKNOWN, Set.of(REJECTED, AWAITING_PAYMENT, CANCELLING, PAID, CANCELLED),
                AWAITING_PAYMENT, Set.of(CANCELLING, PAID, CANCELLED),
                CANCELLING, Set.of(PAID, CANCELLED),
                PAID, Set.of(REFUNDED),
                REJECTED, Set.of(),
                CANCELLED, Set.of(),
                REFUNDED, Set.of());

        private TradeState() {}

        /** {@code from → to} 是不是允许的前进。 */
        public static boolean canAdvance(String from, String to) {
            return from != null && FORWARD.getOrDefault(from, Set.of()).contains(to);
        }

        /** 终态：之后不再变化。 */
        public static boolean terminal(String state) {
            return FORWARD.containsKey(state) && FORWARD.get(state).isEmpty();
        }
    }

    private static String sqlList(List<String> values) {
        return values.stream().map(value -> "'" + value + "'").collect(Collectors.joining(","));
    }

    /** 可信经营主体数据域。 */
    private String entityNo;
    /** 提交号。 */
    private String submissionNo;
    /** 门店。 */
    private String storeNo;
    /** 工单；预约线上付的送审行到店开单前为空。 */
    private String workOrderNo;
    /** 开单草稿 OPEN，或零售门店订单送审 {@link Action}。 */
    private String action;
    /** 幂等键摘要。 */
    private String requestKeyHash;
    /** 参数摘要。 */
    private String payloadHash;
    /** 开单草稿 RECEIVED；零售门店订单送审 BOUND。 */
    private String status;
    /** 受控冻结命令。 */
    private String frozenCommand;
    /** 安全错误码；零售确定性拒绝时也记在这里。 */
    private String failureCode;
    /** 零售门店订单号（{@link Action}）。 */
    private String storeOrderNo;
    /** 交易进度（{@link TradeState}）；开单草稿为空。 */
    private String tradeState;
    /** 零售已收（观察值，最小货币单位）。 */
    private Long tradePaidAmount;
    /** 最近一次观察零售订单的时刻。 */
    private LocalDateTime tradeObservedAt;
    /** 预约号（{@link Action#APPOINTMENT_PREPAY}）。 */
    private String appointmentNo;
    /** 零售试算单号（只有按试算建单的送审行有）；重放建单必须带原试算单。 */
    private String quoteNo;
    /** 零售试算单的确认摘要。 */
    private String quoteDigest;
    /** 试算单到期时刻（UTC）；过期后零售不会再按它建单。 */
    private LocalDateTime quoteExpiresAt;
    /** 零售支付组号；有值表示按试算建的单，完工要向零售记履约。 */
    private String payGroupNo;
    /** 已向零售记到的累计完成份数；小于已完工份数就要补记。 */
    private BigDecimal fulfilledQty;
    /** 最近一次报履约后的零售子单版本；和零售现在的不同就要重报。 */
    private Long fulfilledVersion;
    /** 零售订单已完成或已终结的时刻（UTC）；有值就不再记。 */
    private LocalDateTime fulfilledAt;
}
