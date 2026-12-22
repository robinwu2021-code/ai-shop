package ai.neargo.shop.food.dto;

import ai.neargo.shop.food.policy.SalesRestrictionPolicy;
import ai.neargo.shop.spi.product.CatalogRevisionDeserializer;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Result;

import com.fasterxml.jackson.annotation.JsonAnySetter;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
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

    public record Line(
            @NotBlank @Size(max = 32) String foodLineNo,
            @JsonDeserialize(using = SalesRestrictionPolicy.DecimalDeserializer.class) @NotNull
                    BigDecimal qty,
            String componentNo) {
        public Line(String foodLineNo, BigDecimal qty) {
            this(foodLineNo, qty, null);
        }

        @JsonAnySetter
        public void unknown(String name, Object value) {
            throw new IllegalArgumentException(name);
        }
    }

    public record CreateReq(
            @JsonDeserialize(using = CatalogRevisionDeserializer.class) @NotNull Long batchVersion,
            @NotNull @Size(min = 1, max = 256) List<@Valid Line> lines,
            @NotBlank @Size(max = 255) String reason) {
        public CreateReq {
            if (lines != null) lines = List.copyOf(lines);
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

    /** 列表里的一行。origin：STAFF 店员申请，SHORTAGE 厨房缺货自动生成。 */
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
            List<SummaryLine> lines) {
        public ReturnSummaryVO {
            lines = List.copyOf(lines);
        }
    }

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
            List<SourceItem> items) {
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
            Frozen source) {
        public ReturnVO {
            items = List.copyOf(items);
        }
    }
}
