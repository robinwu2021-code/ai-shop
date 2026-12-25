package ai.neargo.shop.food.dto;

import ai.neargo.shop.food.policy.SalesRestrictionPolicy;
import ai.neargo.shop.spi.product.CatalogRevisionDeserializer;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Result;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonInclude;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import tools.jackson.databind.annotation.JsonDeserialize;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Independent employee kitchen requests never invoke a financial after-sale or reduce original
 * payable amounts.
 */
public final class BusinessReturnContracts {
    public static final String KIND = "BUSINESS_RETURN_V1";

    private BusinessReturnContracts() {}

    /** @param portionNo 退哪一份；不传时在发起的那张桌里按「先没结帐、再没赠送」挑，没分过份的菜不要传 */
    public record Line(
            @NotBlank @Size(max = 32) String foodLineNo,
            @JsonDeserialize(using = SalesRestrictionPolicy.DecimalDeserializer.class) @NotNull
                    BigDecimal qty,
            String componentNo,
            @JsonInclude(JsonInclude.Include.NON_NULL) @Size(max = 32) String portionNo) {
        public Line(String foodLineNo, BigDecimal qty, String componentNo) {
            this(foodLineNo, qty, componentNo, null);
        }

        public Line(String foodLineNo, BigDecimal qty) {
            this(foodLineNo, qty, null);
        }

        @JsonAnySetter
        public void unknown(String name, Object value) {
            throw new IllegalArgumentException(name);
        }
    }

    /** @param checkNo 从哪张预点单发起；菜分到几桌时只退这桌的份。不传又分不清是哪桌的，拒绝 */
    public record CreateReq(
            @JsonDeserialize(using = CatalogRevisionDeserializer.class) @NotNull Long batchVersion,
            @NotNull @Size(min = 1, max = 256) List<@Valid Line> lines,
            @NotBlank @Size(max = 255) String reason,
            @JsonInclude(JsonInclude.Include.NON_NULL) @Size(min = 1, max = 32) String checkNo) {
        public CreateReq {
            if (lines != null) lines = List.copyOf(lines);
        }

        public CreateReq(Long batchVersion, List<Line> lines, String reason) {
            this(batchVersion, lines, reason, null);
        }

        @JsonAnySetter
        public void unknown(String name, Object value) {
            throw new IllegalArgumentException(name);
        }
    }

    public record CancelReq(
            @JsonDeserialize(using = CatalogRevisionDeserializer.class) @NotNull Long version,
            @NotBlank @Size(max = 255) String reason) {
        @JsonAnySetter
        public void unknown(String name, Object value) {
            throw new IllegalArgumentException(name);
        }
    }

    /** 撤回的对外请求：编号放请求体，其余同 {@link CancelReq}。 */
    public record WithdrawReq(
            @NotBlank @Size(max = 32) String returnNo,
            @JsonDeserialize(using = CatalogRevisionDeserializer.class) @NotNull Long version,
            @NotBlank @Size(max = 255) String reason) {
        @JsonAnySetter
        public void unknown(String name, Object value) {
            throw new IllegalArgumentException(name);
        }

        public CancelReq command() {
            return new CancelReq(version, reason);
        }
    }

    /** 退菜列表的条件：不传状态就是还没定案的（待审、批准后等厨房或等订单确认）。 */
    public record ListReq(
            @Size(max = 32) String checkNo,
            @Size(max = 24) String status,
            @Min(1) Integer page,
            @Min(1) @Max(100) Integer size) {}

    /** 驳回：退菜单号、读到的版本、理由。 */
    public record RejectReq(
            @NotBlank @Size(max = 32) String returnNo,
            @JsonDeserialize(using = CatalogRevisionDeserializer.class) @NotNull Long version,
            @NotBlank @Size(max = 255) String reason) {}

    /** 顾客凭扫码会话申请：只能选自己桌批次里的整道菜，批准、退款都由店员做。 */
    public record CustomerApplyReq(
            @Size(max = 32) String sessionNo,
            @NotBlank @Size(max = 32) String batchNo,
            @NotNull @Size(min = 1, max = 100) List<@Valid CustomerLine> lines,
            @NotBlank @Size(max = 255) String reason) {}

    public record CustomerLine(
            @NotBlank @Size(max = 64) String sourceLineRef,
            @JsonDeserialize(using = SalesRestrictionPolicy.DecimalDeserializer.class) @NotNull @Positive
                    BigDecimal quantity) {}

    public record CustomerReturnReq(
            @Size(max = 32) String sessionNo, @NotBlank @Size(max = 32) String returnNo) {}

    /** 顾客看得到的一张退菜：没有操作人、没有厨房处理细节。 */
    public record CustomerReturnVO(
            String returnNo,
            String batchNo,
            String status,
            String reason,
            List<CustomerLine> lines,
            @JsonInclude(JsonInclude.Include.NON_NULL) RefundVO refund) {}

    /** 列表里的一行。origin：STAFF 店员申请，CUSTOMER 顾客申请，SHORTAGE 厨房缺货自动生成，
     * UNCOOKED 没进厨房的整批转来的（批准前可以撤回、驳回，之后异常重新打开），
     * REFUNDED 钱已在订单页整单退完、系统自动停做的（不再退钱），
     * WRITTEN_OFF 没收到钱的外带作废后、系统自动停做的（不退钱）。
     * portions：分到几桌的菜退的是哪几份，审核中也有；没分过的菜不在里面，都没分过就不带。 */
    public record ReturnSummaryVO(
            String returnNo,
            String checkNo,
            String batchNo,
            long version,
            String status,
            String kitchenStatus,
            String origin,
            String reason,
            String actorNo,
            Instant requestedAt,
            List<SummaryLine> lines,
            @JsonInclude(JsonInclude.Include.NON_NULL) RefundVO refund,
            @JsonInclude(JsonInclude.Include.NON_NULL) List<PortionReturn> portions) {
        public ReturnSummaryVO {
            lines = List.copyOf(lines);
        }
    }

    /** 退哪一行、退几件；{@code orderItemId} 是门店订单行 */
    public record RefundLine(long orderItemId, int quantity) {}

    /**
     * 这批菜的钱已经收了：批准时退到哪张门店订单的哪几行。{@code stockOrderNo} 是锁着这批库存的支付单号，
     * 没有零售订单的批次为空（没锁过库存）。{@code amountMinor} 是申请时试算的应退，给批准的人看，实退以退款为准。
     */
    public record RefundTarget(String storeOrderNo, String stockOrderNo, List<RefundLine> lines, long amountMinor,
            String currency) {
        public RefundTarget {
            lines = List.copyOf(lines);
        }
    }

    public record RefundLeg(
            String kind, String paymentMethod, String payOrderNo, long amountMinor, String outcome, String failCode) {}

    /**
     * 退款走到哪了。状态：{@code WAIT_APPROVAL} 还没批准；{@code PROCESSING} 退款中（含要到终端刷卡退）；
     * {@code SUCCEEDED} 退完（现金由店员退给顾客）；{@code FAILED} 有一部分退不成，可以补退；{@code REFUSED} 没受理。
     * 没收过钱、或还没退钱就撤回／驳回的退菜没有这一项。
     */
    public record RefundVO(
            String storeOrderNo,
            String status,
            Long amountMinor,
            Long failedMinor,
            String currency,
            String failCode,
            List<RefundLeg> legs) {}

    public record SummaryLine(String foodLineNo, String componentNo, String skuNo, BigDecimal qty) {}

    /** 厨房停做了一份还没开始做的菜；数量与版本由服务端按当时的出品任务再核。 */
    public record ShortageFact(
            @NotBlank @Size(max = 32) String entityNo,
            @NotBlank @Size(max = 32) String storeNo,
            @NotBlank @Size(max = 32) String actorNo,
            @NotBlank @Size(max = 32) String batchNo,
            @NotBlank @Size(max = 32) String taskNo,
            @NotBlank @Size(max = 64) String eventNo,
            @NotNull BigDecimal qty,
            @Size(max = 255) String reason) {}

    public record ComponentSource(
            String sourceComponentRef,
            String kind,
            String allocationNo,
            Long orderItemId,
            BigDecimal originalQty,
            String unit,
            String coreSnapshotHash,
            Long allocationVersion,
            String componentNo,
            Long componentVersion) {}

    public record SourceItem(
            String foodLineNo,
            String sourceLineRef,
            String mainAllocationNo,
            Long mainOrderItemId,
            BigDecimal qty,
            BigDecimal originalQty,
            Long lineVersion,
            List<ComponentSource> components) {
        public SourceItem {
            components = List.copyOf(components);
        }
    }

    /**
     * Genuine original-owner read is evidence at checkedAt, never a lock on future core payment
     * changes.
     */
    public record OwnerRead(String checkedAt, Result original) {}

    /** 退的是哪一份、几件（TDD-餐饮赠菜合并与按份拆 §3.1） */
    public record PortionReturn(String foodLineNo, String portionNo, BigDecimal qty) {}

    /** @param portions 分过份的菜退的是哪几份；都没分过时不带 */
    public record Frozen(
            String kind,
            int schema,
            String entityNo,
            String storeNo,
            String batchNo,
            Long batchVersion,
            String cartNo,
            Long cartVersion,
            String bindingNo,
            Long bindingVersion,
            String buyerNo,
            String actorNo,
            String reason,
            String sourceHash,
            OwnerRead ownerRead,
            List<SourceItem> items,
            @JsonInclude(JsonInclude.Include.NON_NULL) RefundTarget refund,
            @JsonInclude(JsonInclude.Include.NON_NULL) List<PortionReturn> portions) {
        public Frozen {
            items = List.copyOf(items);
        }
    }

    public record ItemVO(
            String returnItemNo,
            String foodLineNo,
            String sourceLineRef,
            BigDecimal qty,
            String kitchenDisposition,
            String mainAllocationNo) {}

    public record ReturnVO(
            String returnNo,
            String batchNo,
            String storeNo,
            long version,
            String status,
            String financialStatus,
            String kitchenStatus,
            String coreCaseRef,
            boolean refundRequested,
            boolean originalPayableChanged,
            String reason,
            String actorNo,
            List<ItemVO> items,
            Frozen source,
            @JsonInclude(JsonInclude.Include.NON_NULL) RefundVO refund) {
        public ReturnVO {
            items = List.copyOf(items);
        }
    }
}
