package ai.neargo.shop.beauty.dto;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Benefit;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Manual;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;

import tools.jackson.databind.annotation.JsonDeserialize;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Explicit selected scope and original source reference; no caller buyer, money or consumer
 * authority. 随单买的商品不在这里选：工单上没出账的一律带上，所以 {@code tasks} 可以为空（TDD-美业随单买商品）。
 */
public record SubmitServicesReq(
        @JsonProperty(required = true) @JsonSetter(nulls = Nulls.FAIL) long expectedRevision,
        @JsonProperty(required = true) @JsonSetter(nulls = Nulls.FAIL) long expectedScopeRevision,
        List<TaskSelection> tasks,
        List<AddedItem> additions,
        SourceSelection source) {
    public SubmitServicesReq {
        require(
                expectedRevision >= 0
                        && expectedScopeRevision > 0
                        && tasks != null
                        && additions != null);
        tasks = List.copyOf(tasks);
        additions = List.copyOf(additions);
        int quantity = tasks.size();
        var refs = new HashSet<String>();
        for (var task : tasks) {
            require(refs.add(task.taskNo()));
        }
        for (var item : additions) {
            quantity = Math.addExact(quantity, item.quantity());
            require(refs.add(item.clientItemRef()));
        }
        require(source != null && quantity <= 10);
    }

    @JsonAnySetter
    public void unknown(String field, Object value) {
        throw invalid();
    }

    @Override
    public String toString() {
        return "SubmitServicesReq[proof=REDACTED]";
    }

    /** Selects the entire immutable COUNT task without a client quantity override. */
    public record TaskSelection(
            String taskNo,
            @JsonProperty(required = true) @JsonSetter(nulls = Nulls.FAIL) long expectedRevision,
            @JsonProperty(required = true) @JsonSetter(nulls = Nulls.FAIL)
                    long expectedBindingRevision) {
        public TaskSelection {
            reference(taskNo, 32);
            require(expectedRevision >= 0 && expectedBindingRevision >= 0);
        }

        @JsonAnySetter
        public void unknown(String field, Object value) {
            throw invalid();
        }
    }

    /** New tasks must use the explicitly expected published definition version. */
    public record AddedItem(
            String clientItemRef,
            String skuNo,
            String definitionVersionNo,
            @JsonDeserialize(using = CountDeserializer.class) int quantity) {
        public AddedItem {
            reference(clientItemRef, 48);
            reference(skuNo, 32);
            reference(definitionVersionNo, 32);
            require(quantity > 0 && quantity <= 10);
        }

        @JsonAnySetter
        public void unknown(String field, Object value) {
            throw invalid();
        }
    }

    /**
     * 送审即建零售门店销售单（一次送审 = 一张门店订单，TDD-美业结账改走零售门店订单 AC1）：只带顾客和选的活动、券，
     * 价格、优惠金额、付款方式都归零售。
     *
     * @param mode 只有 {@link #STORE_SALE}
     * @param activityChoices 兼容已发布的端：可以不带，带了必须为空
     * @param lines 同上
     * @param counterCustomer 不带就由后端按服务单上的顾客认；带了的照旧核对
     * @param quote 改价、免单后零售给的试算单；不带就由美业自己试算（TDD-美业接零售试算与记履约 §2.1）
     * @param benefit 用哪些活动、哪张券（TDD-行业结账用活动和券 §2.4）；不带就按门店现价。带券要是会员
     * @param manual 店员改价，排在活动和券之后（TDD-美业优惠券与改价 §2.3）
     * @param expectedTotalMinor 顾客看过的应收；算出来不一样就不建单
     */
    public record SourceSelection(
            String mode,
            Map<String, String> activityChoices,
            List<Object> lines,
            @JsonInclude(JsonInclude.Include.NON_NULL) CounterCustomerRef counterCustomer,
            @JsonInclude(JsonInclude.Include.NON_NULL) QuoteRef quote,
            @JsonInclude(JsonInclude.Include.NON_NULL) BenefitChoice benefit,
            @JsonInclude(JsonInclude.Include.NON_NULL) Reprice manual,
            @JsonInclude(JsonInclude.Include.NON_NULL) Long expectedTotalMinor) {
        public static final String STORE_SALE = "STORE_SALE";

        public SourceSelection {
            require(
                    STORE_SALE.equals(mode)
                            && (activityChoices == null || activityChoices.isEmpty())
                            && (lines == null || lines.isEmpty())
                            && (benefit == null
                                    || benefit.couponNo() == null
                                    || counterCustomer == null
                                    || CounterCustomerRef.USER.equals(counterCustomer.kind()))
                            && (expectedTotalMinor == null || expectedTotalMinor >= 0));
        }

        public SourceSelection(
                String mode,
                Map<String, String> activityChoices,
                List<Object> lines,
                CounterCustomerRef counterCustomer,
                QuoteRef quote,
                BenefitChoice benefit) {
            this(mode, activityChoices, lines, counterCustomer, quote, benefit, null, null);
        }

        /** 选了活动、券或改价。 */
        public boolean discounted() {
            return benefit != null || manual != null;
        }

        public SourceSelection(
                String mode,
                Map<String, String> activityChoices,
                List<Object> lines,
                CounterCustomerRef counterCustomer,
                QuoteRef quote) {
            this(mode, activityChoices, lines, counterCustomer, quote, null);
        }

        public SourceSelection(
                String mode,
                Map<String, String> activityChoices,
                List<Object> lines,
                CounterCustomerRef counterCustomer) {
            this(mode, activityChoices, lines, counterCustomer, null, null);
        }

        @JsonAnySetter
        public void unknown(String field, Object value) {
            throw invalid();
        }

        @Override
        public String toString() {
            return "SourceSelection[mode=" + mode + ", proof=REDACTED]";
        }
    }

    /**
     * 这次送审用的活动与券；金额不收，由零售算。
     *
     * @param activityMode {@code AUTO} 自动带出 / {@code EXPLICIT} 只用 {@code activityNos} / {@code NONE} 不用；
     *     空 = 有 {@code activityNos} 按点名，没有就不用
     * @param couponNo 顾客持有的那张券的号
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record BenefitChoice(String activityMode, List<String> activityNos, String couponNo) {
        private static final Set<String> MODES = Set.of(Benefit.AUTO, Benefit.EXPLICIT, Benefit.NONE);

        public BenefitChoice {
            require(activityMode == null || MODES.contains(activityMode));
            if (activityNos != null) {
                require(activityNos.size() <= 20);
                activityNos.forEach(no -> reference(no, 32));
                activityNos = List.copyOf(activityNos);
            }
            if (couponNo != null) {
                reference(couponNo, 32);
            }
        }

        @JsonAnySetter
        public void unknown(String field, Object value) {
            throw invalid();
        }
    }

    /** 店员改价：减多少、原因，形状由零售端口的 {@link Manual} 校验；换算归零售。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Reprice(String kind, Long amountMinor, Integer payableRateBp, String reason) {
        public Reprice {
            new Manual(kind, amountMinor, payableRateBp, reason);
        }

        public Manual toRetail() {
            return new Manual(kind, amountMinor, payableRateBp, reason);
        }

        @JsonAnySetter
        public void unknown(String field, Object value) {
            throw invalid();
        }
    }

    /** 零售试算单的号与确认摘要；金额不经过端上，建单时零售重新核对。 */
    public record QuoteRef(String quoteNo, String confirmationDigest) {
        public QuoteRef {
            reference(quoteNo, 32);
            require(confirmationDigest != null && confirmationDigest.matches("[0-9a-f]{64}"));
        }

        @JsonAnySetter
        public void unknown(String field, Object value) {
            throw invalid();
        }
    }

    private static void reference(String value, int limit) {
        require(
                value != null
                        && !value.isBlank()
                        && value.length() <= limit
                        && value.equals(value.strip()));
    }

    private static void require(boolean valid) {
        if (!valid) {
            throw invalid();
        }
    }

    private static BizException invalid() {
        return BizException.of(ErrorCode.BAD_REQUEST);
    }
}
