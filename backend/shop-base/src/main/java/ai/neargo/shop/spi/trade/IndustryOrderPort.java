package ai.neargo.shop.spi.trade;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Plan;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Credentials;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** Source-authorized formal order creation; no client price or debit authorization is accepted. */
public interface IndustryOrderPort {
    /** 状态取值（零售域状态短值换值表）：只在这里写字面量，别处引用本常量。 */
    String WAIT_FULFILL = "WAIT_FULFILL";
    enum Mode {
        PREPAY,
        POSTPAY
    }

    record Identity(
            String tenantNo,
            String entityNo,
            String storeNo,
            String buyerNo,
            String actorNo,
            @JsonInclude(JsonInclude.Include.NON_NULL) String partyNo) {
        public Identity {
            if (partyNo != null && buyerNo == null) buyerNo = "";
        }

        public Identity(
                String tenantNo, String entityNo, String storeNo, String buyerNo, String actorNo) {
            this(tenantNo, entityNo, storeNo, buyerNo, actorNo, null);
        }
    }

    /**
     * @param manualApprovedBy 报价里店员给的整单折扣（{@code QuoteVO.manual}）是谁授权的，员工号：有改价权限的是店员自己，
     *     没有的是批授权单的店长。行业核过权限才填；报价带折扣而这里为空，零售不建单。不算进请求指纹：重放、撤回认的是同一笔单，不看它
     */
    record Command(
            Identity identity,
            PricingSourceRef source,
            Credentials credentials,
            String quoteNo,
            String confirmationDigest,
            Mode mode,
            String payScene,
            @JsonInclude(JsonInclude.Include.NON_NULL) String manualApprovedBy) {
        public Command(
                Identity identity,
                PricingSourceRef source,
                Credentials credentials,
                String quoteNo,
                String confirmationDigest,
                Mode mode,
                String payScene) {
            this(identity, source, credentials, quoteNo, confirmationDigest, mode, payScene, null);
        }

        public Command withManualApprovedBy(String staffNo) {
            return new Command(identity, source, credentials, quoteNo, confirmationDigest, mode, payScene, staffNo);
        }
    }

    /**
     * qty counts billing units; saleQuantity is the exact physical quantity and never inferred from
     * qty.
     */
    record Allocation(
            String sourceLineNo,
            String componentRef,
            long orderItemId,
            int qty,
            long amountMinor,
            String currency,
            String hash,
            BigDecimal saleQuantity,
            String quantityUnit) {
        public Allocation {
            saleQuantity = saleQuantity == null ? BigDecimal.valueOf(qty) : saleQuantity;
            quantityUnit = quantityUnit == null ? "EA" : quantityUnit;
        }

        public Allocation(
                String line,
                String component,
                long item,
                int qty,
                long amount,
                String currency,
                String hash) {
            this(line, component, item, qty, amount, currency, hash, BigDecimal.valueOf(qty), "EA");
        }
    }

    /**
     * PREPARED has original document identities, null money/currency and no committed item
     * allocations.
     */
    record Result(
            String orderNo,
            String subOrderNo,
            String quoteNo,
            String status,
            String currency,
            Long payAmountMinor,
            long sourceVersion,
            int inventoryLifecycleVersion,
            List<Allocation> allocations,
            String orderMode,
            String fulfillmentStatus,
            boolean acceptedUnpaid,
            Plan inventoryPlan,
            @JsonInclude(JsonInclude.Include.NON_NULL) Long effectiveReceivableMinor,
            @JsonInclude(JsonInclude.Include.NON_NULL) Long receivableAdjustmentMinor,
            @JsonInclude(JsonInclude.Include.NON_NULL) List<Allocation> effectiveAllocations,
            @JsonInclude(JsonInclude.Include.NON_NULL) String amendmentSourceHash) {
        public Result(
                String order,
                String sub,
                String quote,
                String status,
                String currency,
                Long amount,
                long version,
                int lifecycle,
                List<Allocation> allocations,
                String mode,
                String fulfillment,
                boolean accepted,
                Plan plan,
                Long effective,
                Long adjustment) {
            this(
                    order,
                    sub,
                    quote,
                    status,
                    currency,
                    amount,
                    version,
                    lifecycle,
                    allocations,
                    mode,
                    fulfillment,
                    accepted,
                    plan,
                    effective,
                    adjustment,
                    null,
                    null);
        }

        public List<Allocation> actualAllocations() {
            return effectiveAllocations == null ? allocations : effectiveAllocations;
        }

        public Result(
                String order,
                String sub,
                String quote,
                String status,
                String currency,
                Long amount,
                long version,
                int lifecycle,
                List<Allocation> allocations,
                String mode,
                String fulfillment,
                boolean accepted,
                Plan plan) {
            this(
                    order,
                    sub,
                    quote,
                    status,
                    currency,
                    amount,
                    version,
                    lifecycle,
                    allocations,
                    mode,
                    fulfillment,
                    accepted,
                    plan,
                    null,
                    null);
        }

        public Long actualReceivableMinor() {
            return effectiveReceivableMinor == null ? payAmountMinor : effectiveReceivableMinor;
        }

        public Result(
                String orderNo,
                String subOrderNo,
                String quoteNo,
                String status,
                String currency,
                Long amount,
                long version,
                int lifecycle,
                List<Allocation> allocations,
                String mode,
                String fulfillment,
                boolean accepted) {
            this(
                    orderNo,
                    subOrderNo,
                    quoteNo,
                    status,
                    currency,
                    amount,
                    version,
                    lifecycle,
                    allocations,
                    mode,
                    fulfillment,
                    accepted,
                    null);
        }

        public Result {
            allocations = List.copyOf(allocations);
            if (effectiveAllocations != null)
                effectiveAllocations = List.copyOf(effectiveAllocations);
        }

        /**
         * Compatibility for existing PREPAY adapters; absence of proof never authorizes unpaid
         * acceptance.
         */
        public Result(
                String orderNo,
                String subOrderNo,
                String quoteNo,
                String status,
                String currency,
                Long amount,
                long version,
                int lifecycle,
                List<Allocation> allocations) {
            this(
                    orderNo,
                    subOrderNo,
                    quoteNo,
                    status,
                    currency,
                    amount,
                    version,
                    lifecycle,
                    allocations,
                    null,
                    null,
                    false);
        }
    }

    /**
     * 一位买家的多张订单现在的状态（订单号 → 状态，与 {@link Result#status()} 同一取值），给列表用；
     * 不是他的、查不到的不在结果里。一次最多 100 张。
     */
    default Map<String, String> statuses(String tenantNo, String buyerNo, List<String> orderNos) {
        throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }

    /**
     * Advances original lifecycle-3 fulfillment only after the independent inventory owner confirms
     * unpaid acceptance.
     */
    Result acceptUnpaid(Identity identity, String orderNo);

    /**
     * Trusted current-store gateway only; actor is staff, buyer remains a real customer, and no
     * debit is granted.
     */
    default Result placeForStore(Command command, String key) {
        throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }

    /**
     * Explicit registered-buyer staff dine-in capability; existing command fingerprints remain
     * unchanged.
     */
    default Result placeForDiningRoom(Command command, String key) {
        throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }

    /**
     * Replays only the persisted staff identity and original key; never creates a replacement
     * intent.
     */
    default Result queryForStore(Identity identity, String key) {
        throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }

    /**
     * Explicit source-authorized customer/staff service fulfillment. Never grants payment consent.
     */
    default Result placeForService(Command command, String key, String fulfillment, boolean staff) {
        throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }

    Result place(Command command, String key);

    /**
     * Cancels only an uncommitted original staff intent; never cancels accepted service debt or
     * refunds funds.
     */
    default Result cancelForStore(Command command, String key, String fulfillment) {
        throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }

    Result cancel(Command command, String key);

    /**
     * 取消一张还没付的先付订单（餐饮点餐 M9 步骤 7b，给 M11 顾客主动取消先付单用）。身份按 {@link #get} 的口径核对；
     * 只收先付、待付款的单，已付、已关的原样回覆。走零售关单同一段（释放库存、券、积分，发 {@code STORE_ORDER_CANCELLED}）。
     */
    default Result cancelUnpaid(Identity identity, String orderNo, String reason) {
        throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }

    /**
     * 店员撤一张代客开的、还没付的先付订单：按门店归属核对（同 {@link #getForStore}），不要求操作人是顾客。其余同 {@link #cancelUnpaid}。
     */
    default Result cancelUnpaidForStore(Scope scope, String actorNo, String orderNo, String reason) {
        throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }

    Result query(Identity identity, String key);

    Result get(Identity identity, String orderNo);

    Result getForStore(Scope scope, String actorNo, String orderNo);
}
