package ai.neargo.shop.beauty.dto;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;

import tools.jackson.databind.annotation.JsonDeserialize;

import java.util.HashSet;
import java.util.List;
import java.util.Map;

/**
 * Explicit selected scope and original source reference; no caller buyer, money or consumer
 * authority.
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
        require(source != null && quantity > 0 && quantity <= 10);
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
     * 送审即建零售门店销售单（一次送审 = 一张门店订单，TDD-美业结账改走零售门店订单 AC1）：只带顾客，价格、付款方式、券都归零售。
     *
     * @param mode 只有 {@link #STORE_SALE}
     * @param activityChoices 兼容已发布的端：可以不带，带了必须为空
     * @param lines 同上
     * @param quote 改价、免单后零售给的试算单；不带就由美业自己试算（TDD-美业接零售试算与记履约 §2.1）
     */
    public record SourceSelection(
            String mode,
            Map<String, String> activityChoices,
            List<Object> lines,
            CounterCustomerRef counterCustomer,
            @JsonInclude(JsonInclude.Include.NON_NULL) QuoteRef quote) {
        public static final String STORE_SALE = "STORE_SALE";

        public SourceSelection {
            require(
                    STORE_SALE.equals(mode)
                            && counterCustomer != null
                            && (activityChoices == null || activityChoices.isEmpty())
                            && (lines == null || lines.isEmpty()));
        }

        public SourceSelection(
                String mode,
                Map<String, String> activityChoices,
                List<Object> lines,
                CounterCustomerRef counterCustomer) {
            this(mode, activityChoices, lines, counterCustomer, null);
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
