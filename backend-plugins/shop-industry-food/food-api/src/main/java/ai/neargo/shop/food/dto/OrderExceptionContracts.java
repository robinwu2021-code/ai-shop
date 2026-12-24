package ai.neargo.shop.food.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** 要店员处理的点单异常（TDD-餐饮异常处理与补做收尾 §2.6）。 */
public final class OrderExceptionContracts {
    private OrderExceptionContracts() {}

    /** 受理超过一小时还没有出品单。 */
    public static final String KITCHEN_OVERDUE = "KITCHEN_OVERDUE";
    /** 厨房缺货停做了，付过的钱退不出对应的数。 */
    public static final String SHORTAGE_UNREFUNDED = "SHORTAGE_UNREFUNDED";

    /** 在订单中心直接退了款，不是退菜发起的：做不做由店员定。整单退完的，没开始做的系统已经停掉。 */
    public static final String REFUNDED_ELSEWHERE = "REFUNDED_ELSEWHERE";

    /** 预约的客人到店了，预点的菜没能自动送到厨房。 */
    public static final String PREORDER_NOT_SENT = "PREORDER_NOT_SENT";

    /** 有一笔退款还分不清是不是退菜发起的，系统自己再认；店员看不到。 */
    public static final String CHECKING = "CHECKING";
    public static final String OPEN = "OPEN";
    public static final String HANDLED = "HANDLED";

    public static final String SEND_KITCHEN = "SEND_KITCHEN";
    /** 店员确认已用别的方式送厨（例如口头通知），之后不再建出品单。 */
    public static final String COOKED = "COOKED";
    public static final String RETURN = "RETURN";
    public static final String RETRY = "RETRY";
    public static final String CLOSE = "CLOSE";
    /** 系统发现已经在别处解决了，不是人处理的。 */
    public static final String AUTO = "AUTO";

    /** {@code status} 不填是待处理的。 */
    public record ListReq(
            @Pattern(regexp = "OPEN|HANDLED") String status,
            @Size(max = 32) String batchNo,
            @Min(1) @Max(100000) Integer page,
            @Min(1) @Max(100) Integer size) {}

    /** {@code reason} 在 {@code CLOSE} 时必填。 */
    public record HandleReq(
            @NotBlank @Size(max = 64) String exceptionNo,
            @NotNull @Min(0) Long version,
            @NotBlank @Pattern(regexp = "SEND_KITCHEN|COOKED|RETURN|RETRY|CLOSE") String action,
            @Size(max = 255) String reason) {}

    public record ItemVO(String foodLineNo, String skuNo, String title, BigDecimal qty) {}

    /**
     * 还没上完也没停掉的一份活。停做中的用报损，没开始的用停做。
     *
     * @param version 停做、报损时带上
     * @param qty 还剩几份
     * @param startedQty 其中已经开始做的
     */
    public record UnfinishedVO(String batchNo, String taskNo, long version, String foodLineNo, String title,
            BigDecimal qty, BigDecimal startedQty) {}

    /**
     * @param occurredAt 没进厨房的是受理时间，缺货的是记下来的时间
     * @param batchNo 后付整张结账单在别处被退款时为空，看 {@code checkNo}
     * @param refusal 退不了钱、预点菜送不出去的错误码名；没进厨房的为空
     * @param actions 现在能做的处理；处理过的为空
     * @param resolution 怎么处理的；待处理的为空
     * @param fullyRefunded 待处理的「在别处退了款」才有：钱是不是整单退完了；一时查不到为空
     * @param unfinished 整单退完、还没上完也没停掉的；都了了之后系统自己结束这条
     */
    public record ExceptionVO(String exceptionNo, long version, String kind, String status, String batchNo,
            String checkNo, String tableNo, Instant occurredAt, List<ItemVO> items, String refusal,
            List<String> actions, String resolution, String handledBy, Instant handledAt, String reason,
            String returnNo, String refundNo, Long refundMinor, String currency, Boolean fullyRefunded,
            List<UnfinishedVO> unfinished) {}
}
