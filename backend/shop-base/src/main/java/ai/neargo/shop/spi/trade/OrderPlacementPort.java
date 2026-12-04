package ai.neargo.shop.spi.trade;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 开单（TDD-主干挂接端口 §2.5、§2.6，T1）。与行业无关：{@code caller}、{@code sourceType} 是调用方传入的数据，
 * 基座只校验长度，原样保存。价格只认 T0 报价（{@code ord_price_quote}），不收客户端价格。
 *
 * <p>幂等身份是业务键 {@code (tenantNo, storeNo, sourceType, sourceNo, sourceRevision)}：子订单号由它确定性生成；
 * 未付款时同一业务键可以追加行（{@code lineKey} 新），同 {@code lineKey} 同内容为重放，内容不同报 {@code CONFLICT}。
 * 新修订号在旧单未付款时先作废旧单再开新单。每次调用在交易库的一个事务里完成，含挂入到店单。
 */
public interface OrderPlacementPort {

    String PREPAY = "PREPAY";
    String POSTPAY = "POSTPAY";
    String SERVICE = "SERVICE";

    Placement place(Place command);

    Optional<Placement> findPlacement(Identity identity, SourceKey key);

    Placement voidPlacement(Identity identity, SourceKey key, String reasonCode);

    ExecutionAttempt reserveExecution(ExecutionStart start);

    Started recordStarted(ExecutionStart start);

    record Identity(String tenantNo, String entityNo, String storeNo, String buyerNo, String actorNo) {}

    record SourceKey(String sourceType, String sourceNo, long sourceRevision) {}

    record Place(Identity identity, SourceKey key, String caller, String mode, String checkNo, String quoteNo,
            String confirmationDigest, String payScene, List<Line> lines) {}

    /** {@code quoteLineRef} 是报价行编号（{@code ord_price_quote_line.quote_line_no}），价、数量、SKU 都以它为准。 */
    record Line(String lineKey, String skuNo, BigDecimal quantity, String uom, String lineKind, String quoteLineRef) {}

    record Placement(String orderNo, String subOrderNo, String status, String currency, long payAmountMinor,
            long version, boolean replayed, List<PlacedLine> lines) {}

    record PlacedLine(String lineKey, String lineNo, long orderItemId, String skuNo, BigDecimal quantity,
            long amountMinor, String lineKind, String unitNo) {}

    record ExecutionStart(String tenantNo, String entityNo, String storeNo, String unitNo, String startKey,
            String executorType, String executorNo, String workOrderNo, String actorNo) {}

    record ExecutionAttempt(String executionNo, String unitNo, int attemptNo, String state) {}

    record Started(ExecutionAttempt execution, Instant startedAt) {}
}
