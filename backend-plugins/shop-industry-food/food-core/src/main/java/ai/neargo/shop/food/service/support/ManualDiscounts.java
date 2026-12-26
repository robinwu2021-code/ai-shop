package ai.neargo.shop.food.service.support;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.CashStepPolicy;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.ManualOff;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.food.dto.DiningCheckoutConfirm;
import ai.neargo.shop.food.dto.DiningManualDiscount;
import ai.neargo.shop.food.dto.DiningPlaceAuthority;
import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbSettlement;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.spi.merchant.ManagerGrantPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.PricingCheckoutPort.QuoteVO;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Currency;
import java.util.function.Supplier;
import org.springframework.dao.DuplicateKeyException;
import tools.jackson.databind.ObjectMapper;

/** 结帐与先付下单时的人工折扣（TDD-餐饮结帐折扣抹零与会员券 §3）：减多少、店长授权、操作记录。 */
public class ManualDiscounts {
    /** 与 {@code BizPerms.ORDER_REPRICE} 同一个码；本模块不依赖权限模块 */
    static final String PERM = "biz:order:reprice";
    /** 与 {@code BizPerms.labelOf(ORDER_REPRICE)} 相同，拒绝时告诉店员缺哪个权限 */
    public static final String PERM_LABEL = "收银时改成交价";
    public static final String ACTION = "CHECKOUT_DISCOUNT";

    private final Supplier<ManagerGrantPort> grants;
    private final OperationReceiptMapper receipts;
    private final ObjectMapper json;
    private final Clock clock;

    public ManualDiscounts(Supplier<ManagerGrantPort> grants, OperationReceiptMapper receipts, ObjectMapper json,
            Clock clock) {
        this.grants = grants;
        this.receipts = receipts;
        this.json = json;
        this.clock = clock;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record Record(DiningManualDiscount manual, long discountMinor, long dueMinor, String currency,
            String approverNo, String grantNo) { }

    /**
     * 减多少，取整与零售柜台相同：减额向下取到收得到的步长，有角分的币种按比例时应付四舍五入到分。
     *
     * @param goods 活动之后的菜钱，不含服务费
     * @param fee   照收的服务费等
     */
    static long off(DiningManualDiscount manual, long goods, long fee, String currency, long step) {
        if (!manual.isShapeValid()) throw BizException.of(ErrorCode.BAD_REQUEST);
        long asked = DiningManualDiscount.AMOUNT.equals(manual.kind()) ? manual.amountMinor()
                : ManualOff.percent(goods, manual.payableRateBp(), step);
        long off = CashStepPolicy.floor(asked, step);
        // 整单免费走赠菜，不走折扣：至少收 1 元
        if (off <= 0 || off > goods || goods + fee - off < least(currency))
            throw BizException.of(ErrorCode.STORE_ORDER_TOTAL_INVALID);
        return off;
    }

    /** 至少收这么多：1 元 */
    private static long least(String currency) {
        return (long) Math.pow(10, Currency.getInstance(currency).getDefaultFractionDigits());
    }

    /**
     * 核销店长授权单；没带授权单说明调用方已核过操作人自己能打折，回空。不能在事务里。
     *
     * @param usedBy   这次结帐的请求键：同一次结帐重送还认同一张
     * @param orderNo  给哪张单打折：帐单号，按批次结的是批次号
     * @param offMinor 实际减多少，不能比店长批的多
     */
    ManagerGrantPort.Approval approve(String entity, String store, DiningCheckoutConfirm confirm, String usedBy,
            String orderNo, long offMinor) {
        return confirm == null || confirm.grantNo() == null ? null
                : consume(entity, store, confirm.grantNo(), confirm.requesterNo(), usedBy, orderNo, offMinor);
    }

    /**
     * 先付下单时核报价里的人工折扣：操作人自己能改价的，授权人就是他自己，没有授权单号；不能的核销店长授权单。不能在事务里。
     * 看的是 {@code quote.manual()}，不是减价清单：标价带零头时抹掉的「取整」在清单里也叫 MANUAL。
     *
     * @param cartNo 授权单绑的是购物车号
     * @param usedBy 这次下单的请求键：重送还认同一张
     */
    public ManagerGrantPort.Approval approvePlacement(String entity, String store, String cartNo, QuoteVO quote,
            DiningPlaceAuthority authority, String usedBy) {
        if (quote.totals().receivableMinor() < least(quote.currency()))
            throw BizException.of(ErrorCode.STORE_ORDER_TOTAL_INVALID);
        if (authority != null && authority.reprice()) {
            // 零售要记是谁授权的，说不出是哪位员工就不能打
            if (authority.requesterNo() == null) throw BizException.of(ErrorCode.FORBIDDEN);
            return new ManagerGrantPort.Approval(null, authority.requesterNo());
        }
        if (authority == null || authority.grantNo() == null)
            throw BizException.of(ErrorCode.BIZ_ROLE_FORBIDDEN, PERM_LABEL);
        return consume(entity, store, authority.grantNo(), authority.requesterNo(), usedBy, cartNo,
                offMinor(quote));
    }

    /** 店员给的那一笔排在「取整」前面；取整在清单里也叫 MANUAL，不算 */
    private static long offMinor(QuoteVO quote) {
        return quote.discounts() == null ? 0 : quote.discounts().stream()
                .filter(d -> IndustryStoreOrderPort.Discount.MANUAL.equals(d.kind()))
                .mapToLong(IndustryStoreOrderPort.Discount::amountMinor).findFirst().orElse(0);
    }

    private ManagerGrantPort.Approval consume(String entity, String store, String grantNo, String requesterNo,
            String usedBy, String orderNo, long offMinor) {
        var port = grants.get();
        if (port == null) throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
        if (requesterNo == null) throw BizException.of(ErrorCode.BAD_REQUEST);
        return port.consumeFor(entity, store, grantNo, PERM, requesterNo, usedBy, orderNo, offMinor);
    }

    /** 先付批次建成时记一笔；调用方只在第一次绑定零售单时调，同一个事务 */
    public void recordPlacement(FnbOrderBatch batch, QuoteVO quote, ManagerGrantPort.Approval approval) {
        var manual = quote.manual();
        // 自己有权限打的，记录里不写授权人，操作人就是他
        boolean granted = approval != null && approval.grantNo() != null;
        insert(batch.getEntityNo(), batch.getStoreNo(), PickupReceipts.BATCH, batch.getBatchNo(), batch.getRequestKey(),
                batch.getOperatorNo(), manual.reason(), UtcTime.now(clock),
                new Record(new DiningManualDiscount(manual.kind(), manual.amountMinor(), manual.payableRateBp(),
                        manual.reason()), offMinor(quote), quote.totals().receivableMinor(), quote.currency(),
                        granted ? approval.approverNo() : null, granted ? approval.grantNo() : null));
    }

    /** 记进这桌（或这批外带）的操作记录；一张结帐单只有一条，重复调用不多写 */
    void record(FnbSettlement settlement, DiningPostpayCheckout.Postpay frozen, String batchNo, String actor) {
        var promotion = frozen.promotion();
        var manual = promotion.chosen().manual();
        // 帐单的操作记录都是本机时间，外带批次的是 UTC（TDD-餐饮整桌操作记录与取消结帐提醒 §1）：混着写，读出来会差几小时
        var now = batchNo == null ? RowTimes.local(clock.instant())
                : UtcTime.now(clock);
        try {
            insert(settlement.getEntityNo(), settlement.getStoreNo(), batchNo == null ? "CHECK" : PickupReceipts.BATCH,
                    batchNo == null ? frozen.checkNo() : batchNo, settlement.getSettlementNo(), actor, manual.reason(),
                    now, new Record(manual, promotion.manualMinor(), frozen.dueMinor(), frozen.currency(),
                            promotion.approverNo(), promotion.grantNo()));
        } catch (DuplicateKeyException already) {
            // 上次记完就断了，这次是补建
        }
    }

    private void insert(String entity, String store, String objectType, String objectNo, String requestNo,
            String actor, String reason, LocalDateTime now, Record result) {
        var row = new FnbOperationReceipt();
        row.setTenantNo("MAIN");
        row.setVersion(0L);
        row.setDeleted(0);
        row.setCreatedBy(actor);
        row.setUpdatedBy(actor);
        row.setCreatedAt(now);
        row.setUpdatedAt(now);
        row.setEntityNo(entity);
        row.setStoreNo(store);
        row.setOperationNo(BizKey.next("FACT"));
        row.setObjectType(objectType);
        row.setObjectNo(objectNo);
        row.setAction(ACTION);
        row.setRequestNo(requestNo);
        row.setOperatorNo(actor);
        row.setReason(reason);
        row.setResultJson(json.writeValueAsString(result));
        receipts.insert(row);
    }
}
