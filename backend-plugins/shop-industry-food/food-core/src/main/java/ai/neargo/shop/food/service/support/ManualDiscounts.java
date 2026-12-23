package ai.neargo.shop.food.service.support;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.CashStepPolicy;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.DiningCheckoutConfirm;
import ai.neargo.shop.food.dto.DiningManualDiscount;
import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.entity.FnbSettlement;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.spi.merchant.ManagerGrantPort;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Currency;
import java.util.function.Supplier;
import org.springframework.dao.DuplicateKeyException;
import tools.jackson.databind.ObjectMapper;

/** 结帐时的人工折扣（TDD-餐饮结帐折扣抹零与会员券 §3）：减多少、店长授权、操作记录。 */
public class ManualDiscounts {
    /** 与 {@code BizPerms.ORDER_REPRICE} 同一个码；本模块不依赖权限模块 */
    static final String PERM = "biz:order:reprice";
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
                : step == 1 ? goods - (Math.multiplyExact(goods, (long) manual.payableRateBp()) + 5_000) / 10_000
                : Math.multiplyExact(goods, 10_000L - manual.payableRateBp()) / 10_000;
        long off = CashStepPolicy.floor(asked, step);
        // 整单免费走赠菜，不走折扣：至少收 1 元
        long least = (long) Math.pow(10, Currency.getInstance(currency).getDefaultFractionDigits());
        if (off <= 0 || off > goods || goods + fee - off < least)
            throw BizException.of(ErrorCode.STORE_ORDER_TOTAL_INVALID);
        return off;
    }

    /**
     * 核销店长授权单；没带授权单说明调用方已核过操作人自己能打折，回空。不能在事务里。
     *
     * @param usedBy 这次结帐的请求键：同一次结帐重送还认同一张
     */
    ManagerGrantPort.Approval approve(String entity, String store, DiningCheckoutConfirm confirm, String usedBy) {
        if (confirm == null || confirm.grantNo() == null) return null;
        var port = grants.get();
        if (port == null) throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
        if (confirm.requesterNo() == null) throw BizException.of(ErrorCode.BAD_REQUEST);
        return port.consume(entity, store, confirm.grantNo(), PERM, confirm.requesterNo(), usedBy);
    }

    /** 记进这桌（或这批外带）的操作记录；一张结帐单只有一条，重复调用不多写 */
    void record(FnbSettlement settlement, DiningPostpayCheckout.Postpay frozen, String batchNo, String actor) {
        var promotion = frozen.promotion();
        var manual = promotion.chosen().manual();
        var row = new FnbOperationReceipt();
        // 帐单的操作记录都是本机时间，外带批次的是 UTC（TDD-餐饮整桌操作记录与取消结帐提醒 §1）：混着写，读出来会差几小时
        var now = batchNo == null ? RowTimes.local(clock.instant())
                : LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        row.setTenantNo("MAIN");
        row.setVersion(0L);
        row.setDeleted(0);
        row.setCreatedBy(actor);
        row.setUpdatedBy(actor);
        row.setCreatedAt(now);
        row.setUpdatedAt(now);
        row.setEntityNo(settlement.getEntityNo());
        row.setStoreNo(settlement.getStoreNo());
        row.setOperationNo(BizKey.next("FACT"));
        row.setObjectType(batchNo == null ? "CHECK" : PickupReceipts.BATCH);
        row.setObjectNo(batchNo == null ? frozen.checkNo() : batchNo);
        row.setAction(ACTION);
        row.setRequestNo(settlement.getSettlementNo());
        row.setOperatorNo(actor);
        row.setReason(manual.reason());
        row.setResultJson(json.writeValueAsString(new Record(manual, promotion.manualMinor(), frozen.dueMinor(),
                frozen.currency(), promotion.approverNo(), promotion.grantNo())));
        try {
            receipts.insert(row);
        } catch (DuplicateKeyException already) {
            // 上次记完就断了，这次是补建
        }
    }
}
