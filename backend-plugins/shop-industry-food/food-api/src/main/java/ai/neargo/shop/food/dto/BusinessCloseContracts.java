package ai.neargo.shop.food.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;

/** Source metrics distinguish restaurant metadata from authoritative financial evidence. */
public final class BusinessCloseContracts {
    private BusinessCloseContracts() {}

    public record DayVO(
            String dayNo,
            LocalDate businessDate,
            String policyNo,
            LocalDateTime startsAt,
            LocalDateTime endsAt,
            String status,
            String currentCloseRefs,
            long version) {}

    /**
     * 一件没处理完的事：哪一单、为什么、去哪处理。
     *
     * @param kind         大类：AR 应收未收、PAY_UNKNOWN 收款没结果、REFUND 退菜退款没完成、ORDER_EXCEPTION 点单异常、
     *                     SYNC 其他要跟进的。只有 SYNC 能结转到下一天，其余都要先处理完才能关账
     * @param sourceRef    要处理的那一笔：帐单号、批次号、退菜单号、异常编号
     * @param reason       为什么没处理完，取值见 TDD-餐饮日结收尾 §5
     * @param handleAt     去哪处理，取值见同一节
     * @param businessDate 它属于哪个营业日；可能早于正在关的这一天
     * @param amountMinor  牵涉的金额；说不出就为空
     * @param originalRef  前几天留下来的那条才有：最早是哪一件，批次号、营运事项号、预订单号、交接号
     * @param originalDate 那件的营业日
     * @param originalReason 那件是哪一种：ORDER_PENDING、OPERATION_CASE、SERVICE_FORM、HANDOVER
     * @param ownerNo      最近一次留下来时定的负责人
     * @param ownerName    姓名在读的时候查，不进签核快照；查不到就没有，页面显示编号
     * @param proposedBy   最近一次是谁提出的
     * @param carryReason  最近一次写的原因
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Issue(
            String kind,
            String sourceRef,
            String reason,
            String handleAt,
            LocalDate businessDate,
            String batchNo,
            String checkNo,
            String tableNo,
            String tableName,
            Long amountMinor,
            String originalRef,
            LocalDate originalDate,
            String originalReason,
            String ownerNo,
            String ownerName,
            String proposedBy,
            String proposedByName,
            String carryReason) {
        public Issue(String kind, String sourceRef, String reason, String handleAt, LocalDate businessDate,
                String batchNo, String checkNo, String tableNo, String tableName, Long amountMinor) {
            this(kind, sourceRef, reason, handleAt, businessDate, batchNo, checkNo, tableNo, tableName, amountMinor,
                    null, null, null, null, null, null, null, null);
        }

        public Issue withOrigin(String ref, LocalDate date, String why) {
            return new Issue(kind, sourceRef, reason, handleAt, businessDate, batchNo, checkNo, tableNo, tableName,
                    amountMinor, ref, date, why, ownerNo, ownerName, proposedBy, proposedByName, carryReason);
        }

        public Issue withCarry(String owner, String proposer, String why) {
            return new Issue(kind, sourceRef, reason, handleAt, businessDate, batchNo, checkNo, tableNo, tableName,
                    amountMinor, originalRef, originalDate, originalReason, owner, null, proposer, null, why);
        }

        public Issue withTable(String no, String name) {
            return new Issue(kind, sourceRef, reason, handleAt, businessDate, batchNo, checkNo, no, name, amountMinor,
                    originalRef, originalDate, originalReason, ownerNo, ownerName, proposedBy, proposedByName,
                    carryReason);
        }

        public Issue withNames(Map<String, String> names) {
            if (ownerNo == null && proposedBy == null) return this;
            return new Issue(kind, sourceRef, reason, handleAt, businessDate, batchNo, checkNo, tableNo, tableName,
                    amountMinor, originalRef, originalDate, originalReason, ownerNo,
                    ownerNo == null ? null : names.get(ownerNo), proposedBy,
                    proposedBy == null ? null : names.get(proposedBy), carryReason);
        }
    }

    /**
     * 这个营业日的单收了多少（最小货币单位），逐单取自零售。按下单的营业日算：跨日收的、跨日退的都算回原来那天；
     * 原来那天已经关帐的不再改，之后退的算在退款当天。
     *
     * @param refundedMinor    退款，含 {@code lateRefundedMinor}
     * @param netMinor         实收 − 退款
     * @param uncollectedMinor 客人走了还没收的；有哪张说不出金额时不含那张
     * @param writtenOffMinor  作废成坏帐的，不算在实收里
     * @param lateCollectedMinor 上次日结列为未收、或没落定留到后面才成单，这天收到的。它属于前几天的单，不含在 {@code collectedMinor} 里；
     *                         零售把它算在收款当天，对帐时要加上这一项
     * @param lateRefundedMinor 其中有多少是退已关帐那几天的单
     */
    public record Money(
            long collectedMinor,
            long refundedMinor,
            long netMinor,
            long uncollectedMinor,
            long writtenOffMinor,
            long lateCollectedMinor,
            long lateRefundedMinor) {}

    /** 这天赠掉的菜，不在实收里。{@code count} 是几笔，{@code amountMinor} 是免掉多少；赠过又退掉的不算 */
    public record Gifts(long count, long amountMinor) {}

    /**
     * 这天不是餐饮的单收了多少，只给人看，不并进 {@link Money}。
     *
     * @param count          收过钱的单有几张
     * @param collectedMinor 实收，不减退款
     * @param refundedMinor  这天退出去的，正数
     */
    public record PosSales(long count, long collectedMinor, long refundedMinor) {}

    /** 没有这一栏就是没有，明确写着 null 才是读不到；默认的读法把两样都当成读不到，快照就比不上了 */
    static final class PosSalesReader extends ValueDeserializer<Optional<PosSales>> {
        @Override
        public Optional<PosSales> deserialize(JsonParser parser, DeserializationContext context) {
            return Optional.of(context.readValue(parser, PosSales.class));
        }

        @Override
        public Optional<PosSales> getNullValue(DeserializationContext context) {
            return Optional.empty();
        }

        @Override
        public Object getAbsentValue(DeserializationContext context) {
            return null;
        }
    }

    public record ReportVO(
            LocalDate businessDate,
            String currency,
            long batchCount,
            Map<String, BigDecimal> quantitiesByUnit,
            Map<String, BigDecimal> originalOrderServiceQuantitiesByActionUnit,
            String returnAndServiceScope,
            long settlementAttemptCount,
            long requestedDueMinor,
            long returnCount,
            String salesCompleteness,
            String settlementCompleteness,
            String refundCompleteness,
            List<Issue> issues,
            String sourceHash,
            @JsonInclude(JsonInclude.Include.NON_NULL)
                    List<OrderReceivable> originalOrderReceivables,
            /** 各批零售原单的应收，只减没付款就退的菜；不扣赠菜、折扣、抹零，不能拿来和实收比 */
            @JsonInclude(JsonInclude.Include.NON_NULL) Long effectiveReceivableMinor,
            @JsonInclude(JsonInclude.Include.NON_NULL) Long receivableAdjustmentMinor,
            Money money,
            /**
             * 客人走了还没收钱的单，每天都会再列，直到收了或作废。{@code businessDate} 等于这天的，签的人要确认；
             * 更早的只提示
             */
            List<Issue> uncollected,
            /** 上次日结列为未收、或没落定留到后面才成单，这次收回来的，逐单列出；{@code businessDate} 是原来那天 */
            List<Issue> lateCollected,
            /** 这天退的、原来那天已经关了帐的，逐笔列出；{@code businessDate} 是原来那天 */
            List<Issue> lateRefunded,
            /** 这天出现过的币种；都签完才算关闭 */
            List<String> currencies,
            /** 没赠过不带 */
            @JsonInclude(JsonInclude.Include.NON_NULL) Gifts gifts,
            /** 现在关到哪了；只有查报表时带，签核快照里没有 */
            @JsonInclude(JsonInclude.Include.NON_NULL) Closing closing,
            /**
             * 收银另收。返回前才补，签核快照里没有这一栏；返回时读不到就明确给 null（{@code Optional.empty()}），
             * 和三个 0 分得开
             */
            @JsonInclude(JsonInclude.Include.NON_NULL) @JsonDeserialize(using = PosSalesReader.class)
                    Optional<PosSales> posSales) {
        public ReportVO {
            if (originalOrderReceivables != null)
                originalOrderReceivables = List.copyOf(originalOrderReceivables);
        }

        public ReportVO withClosing(Closing value) {
            return with(issues, value, posSales);
        }

        /** @param value 读不到给 null */
        public ReportVO withPosSales(PosSales value) {
            return with(issues, closing, Optional.ofNullable(value));
        }

        /** 前几天留下来的那几条补上负责人、提出人的姓名 */
        public ReportVO withNames(Map<String, String> names) {
            return with(issues.stream().map(i -> i.withNames(names)).toList(), closing, posSales);
        }

        private ReportVO with(List<Issue> rows, Closing value, Optional<PosSales> pos) {
            return new ReportVO(businessDate, currency, batchCount, quantitiesByUnit,
                    originalOrderServiceQuantitiesByActionUnit, returnAndServiceScope, settlementAttemptCount,
                    requestedDueMinor, returnCount, salesCompleteness, settlementCompleteness, refundCompleteness,
                    rows, sourceHash, originalOrderReceivables, effectiveReceivableMinor,
                    receivableAdjustmentMinor, money, uncollected, lateCollected, lateRefunded, currencies, gifts, value,
                    pos);
        }
    }

    /** @param dayStatus 营业日状态 OPEN、CLOSING、CLOSED；还没开过就为空 */
    public record Closing(String dayStatus, List<CurrencyClose> currencies) {
        public Closing withNames(Map<String, String> names) {
            return new Closing(dayStatus, currencies.stream().map(c -> c.withNames(names)).toList());
        }
    }

    /** 一个币种签了没有；没签时 {@code closeNo}、{@code signedAt}、{@code signedBy} 为空。 */
    public record CurrencyClose(String currency, boolean signed, String closeNo, LocalDateTime signedAt,
            String signedBy,
            /** 姓名在读的时候查；查不到就没有，页面显示编号 */
            @JsonInclude(JsonInclude.Include.NON_NULL) String signedByName) {
        public CurrencyClose withNames(Map<String, String> names) {
            return new CurrencyClose(currency, signed, closeNo, signedAt, signedBy,
                    signedBy == null ? null : names.get(signedBy));
        }
    }

    /** 一段日期各天关了没有；两头都算，最多 62 天。 */
    public record DaysReq(@NotNull LocalDate from, @NotNull LocalDate to) {}

    /** 一天的关账情况。没开过营业日的那天不在清单里；{@code signed} 只列签了的币种。 */
    public record DayClosing(LocalDate businessDate, String dayStatus, List<CurrencyClose> signed) {
        public DayClosing withNames(Map<String, String> names) {
            return new DayClosing(businessDate, dayStatus, signed.stream().map(c -> c.withNames(names)).toList());
        }
    }

    public record OrderReceivable(
            String batchNo,
            String orderNo,
            String subOrderNo,
            String currency,
            long originalMinor,
            long effectiveMinor,
            long adjustmentMinor,
            String amendmentSourceHash,
            String evidenceHash) {}

    public record CloseVO(
            String closeNo,
            String dayNo,
            String currency,
            int revision,
            String status,
            String snapshotHash,
            String previousCloseNo,
            String previewedBy,
            String signedBy,
            LocalDateTime signedAt,
            ReportVO report,
            long version,
            /** 姓名在读的时候查；查不到就没有，页面显示编号 */
            @JsonInclude(JsonInclude.Include.NON_NULL) String previewedByName,
            @JsonInclude(JsonInclude.Include.NON_NULL) String signedByName) {
        public CloseVO withPosSales(PosSales value) {
            return new CloseVO(closeNo, dayNo, currency, revision, status, snapshotHash, previousCloseNo,
                    previewedBy, signedBy, signedAt, report.withPosSales(value), version, previewedByName, signedByName);
        }

        public CloseVO withNames(Map<String, String> names) {
            return new CloseVO(closeNo, dayNo, currency, revision, status, snapshotHash, previousCloseNo,
                    previewedBy, signedBy, signedAt, report == null ? null : report.withNames(names), version,
                    previewedBy == null ? null : names.get(previewedBy),
                    signedBy == null ? null : names.get(signedBy));
        }
    }

    public record PreviewReq(
            @NotNull LocalDate businessDate,
            @NotBlank @Pattern(regexp = "[A-Z]{3}") String currency) {}

    public record SignReq(
            @NotBlank @Size(max = 32) String closeNo,
            @NotBlank @Pattern(regexp = "[a-f0-9]{64}") String snapshotHash,
            /** 签的人确认这天的未收可以先关帐；没有当天的未收时不用给 */
            Boolean acceptUncollected) {}

    public record OpenReq(@NotNull LocalDate businessDate) {}

    public record CloseReq(@NotBlank @Size(max = 32) String closeNo) {}

    /** 结转、批准要指明是哪份日结的哪一件 */
    public record CarryCreateReq(
            @NotBlank @Size(max = 32) String closeNo,
            @NotBlank @Size(max = 32) String exceptionNo,
            @NotNull @Min(0) Long version,
            @NotBlank @Size(max = 32) String ownerNo,
            @NotBlank @Size(max = 32) String nextDayNo,
            @NotBlank @Size(max = 255) String reason) {}

    public record CarryApproveReq(
            @NotBlank @Size(max = 32) String closeNo,
            @NotBlank @Size(max = 32) String exceptionNo,
            @NotNull @Min(0) Long version) {}

    /**
     * Local work ownership and two-person review; never a financial settlement approval.
     *
     * <p>三个姓名是读的时候查的，查不到就没有，页面显示编号。
     */
    public record ExceptionVO(
            String exceptionNo,
            String closeNo,
            String kind,
            String sourceRef,
            String status,
            String ownerNo,
            String nextDayNo,
            String reason,
            String proposedBy,
            String approvedBy,
            LocalDateTime approvedAt,
            String approvalRef,
            long version,
            @JsonInclude(JsonInclude.Include.NON_NULL) String ownerName,
            @JsonInclude(JsonInclude.Include.NON_NULL) String proposedByName,
            @JsonInclude(JsonInclude.Include.NON_NULL) String approvedByName) {

        /** @param names 员工编号 → 姓名 */
        public ExceptionVO withNames(Map<String, String> names) {
            return new ExceptionVO(exceptionNo, closeNo, kind, sourceRef, status, ownerNo, nextDayNo, reason,
                    proposedBy, approvedBy, approvedAt, approvalRef, version,
                    ownerNo == null ? null : names.get(ownerNo),
                    proposedBy == null ? null : names.get(proposedBy),
                    approvedBy == null ? null : names.get(approvedBy));
        }
    }

    /** 留下来的那件现在怎样了；页面只看它决定写什么。 */
    public enum CarryOutcome {
        /** 单已送到厨房 */
        SENT(true),
        /** 客人已付清，正在送厨房；几分钟内没送到会另外列成点单异常 */
        PAID(true),
        /** 确定没有这张单，也没有收钱 */
        NOT_SENT(true),
        /** 单已撤掉 */
        CANCELLED(true),
        /** 先付单建成了，等客人付款 */
        WAIT_PAY(false),
        /** 送单还是没有结果 */
        UNKNOWN(false),
        /** 营运事项、预订、交接办完了 */
        DONE(true),
        /** 营运事项、预订、交接还没办完 */
        PENDING(false);

        private final boolean resolved;

        CarryOutcome(boolean resolved) { this.resolved = resolved; }

        /** 办完了没有；办完的不再列 */
        public boolean resolved() { return resolved; }
    }

    /**
     * 留下来的一件。编号与日期的意思同 {@link Issue}。
     *
     * @param carriedTo 留到哪个营业日
     * @param state     那件事自己的状态；查不到了就没有
     * @param mine      是不是交给看的这个人
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CarryItem(
            String exceptionNo,
            String currency,
            String originalRef,
            LocalDate originalDate,
            String originalReason,
            String ownerNo,
            String ownerName,
            String proposedBy,
            String proposedByName,
            String carryReason,
            LocalDate carriedTo,
            CarryOutcome outcome,
            String state,
            boolean mine) {
        public CarryItem withNames(Map<String, String> names) {
            return new CarryItem(exceptionNo, currency, originalRef, originalDate, originalReason, ownerNo,
                    names.get(ownerNo), proposedBy, names.get(proposedBy), carryReason, carriedTo, outcome, state,
                    mine);
        }
    }

    /** @param all 是全店的，还是只有自己负责的 */
    public record CarryList(boolean all, List<CarryItem> items) {
        public CarryList withNames(Map<String, String> names) {
            return new CarryList(all, items.stream().map(i -> i.withNames(names)).toList());
        }
    }

    public record CarryCheckReq(@NotBlank @Size(max = 32) String exceptionNo) {}

    /**
     * 再查一次的结果。
     *
     * @param resolved 办完了，清单里不再有它
     * @param checked  这次有没有真的查到；没查到时 {@code outcome} 是现在的状态，可以再按
     */
    public record CarryCheck(boolean resolved, boolean checked, CarryOutcome outcome, String state, CarryItem item) {
        public CarryCheck withNames(Map<String, String> names) {
            return new CarryCheck(resolved, checked, outcome, state, item.withNames(names));
        }
    }

    /** 能选的结转负责人；没填姓名的没有 {@code name}，页面显示编号 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CarryOwner(String staffNo, String name) {}

    public record ProposeCarryReq(
            @NotNull @Min(0) Long version,
            @NotBlank @Size(max = 32) String ownerNo,
            @NotBlank @Size(max = 32) String nextDayNo,
            @NotBlank @Size(max = 255) String reason) {}

    public record ApproveCarryReq(@NotNull @Min(0) Long version) {}

    public record AdjustmentReq(
            @NotBlank @Size(max = 32) String originalCloseNo,
            @NotBlank @Size(max = 32) String currentDayNo,
            @NotBlank @Size(max = 64) String coreReference,
            @NotBlank @Size(max = 255) String reason,
            /** 提出者从主管里选的同意人（员工编号）；对外的接口提交时重新核对 */
            @NotBlank @Size(max = 32) String approverNo) {}

    /** 同意人是提出者选的，本人没有确认过 */
    public static final String CHOSEN_BY_PROPOSER = "CHOSEN_BY_PROPOSER";

    /**
     * 关帐后补记的一笔。
     *
     * @param approvalKind {@link #CHOSEN_BY_PROPOSER}；以前随手填的没有，{@code approverNo} 是当时填的原文
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AdjustmentVO(
            String adjustmentNo,
            String closeNo,
            String dayNo,
            String coreReference,
            String reason,
            String proposerNo,
            String proposerName,
            String approverNo,
            String approverName,
            String approvalKind,
            Instant createdAt) {
        public AdjustmentVO withNames(Map<String, String> names) {
            return new AdjustmentVO(adjustmentNo, closeNo, dayNo, coreReference, reason, proposerNo,
                    names.get(proposerNo), approverNo, names.get(approverNo), approvalKind, createdAt);
        }
    }

    /** 能选的同意人；没填姓名的没有 {@code name}，页面显示编号 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Approver(String staffNo, String name) {}

    /** @param unavailableReason 一个都选不了时的原因，现在只有 {@code NO_OTHER_APPROVER}；有人可选就没有 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ApproversVO(List<Approver> approvers, String unavailableReason) {}
}
