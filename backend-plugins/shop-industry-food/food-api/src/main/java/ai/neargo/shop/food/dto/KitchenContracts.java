package ai.neargo.shop.food.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import ai.neargo.shop.food.policy.SalesRestrictionPolicy;
import ai.neargo.shop.spi.inventory.MaterialCatalogFacts;
import ai.neargo.shop.spi.product.CatalogRevisionDeserializer;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import tools.jackson.databind.annotation.JsonDeserialize;

/** Commands carry deltas; accepted order quantities and frozen routing remain server authority. */
public final class KitchenContracts {
    private KitchenContracts() { }
    public record FrozenRoute(String skuNo, String stationNo, String taskRole, long routeVersion,
            String revisionNo, String contentHash) { }
    public record FrozenRoutes(List<FrozenRoute> routes) {
        public FrozenRoutes { routes = List.copyOf(routes); }
    }
    public record TaskActionReq(@JsonDeserialize(using=CatalogRevisionDeserializer.class) @NotNull Long version,
            @JsonDeserialize(using=MaterialCatalogFacts.TextDeserializer.class)
            @NotBlank @Size(max=24) String action,
            @JsonDeserialize(using=SalesRestrictionPolicy.DecimalDeserializer.class) @NotNull BigDecimal qty,
            @Size(max=255) String reason) {
        @JsonAnySetter public void unknown(String name,Object value) { throw new IllegalArgumentException(name); }
    }
    public record TaskDeltaReq(@JsonDeserialize(using=CatalogRevisionDeserializer.class) @NotNull Long version,
            @JsonDeserialize(using=SalesRestrictionPolicy.DecimalDeserializer.class) @NotNull BigDecimal qty,
            @Size(max=255) String reason) {
        @JsonAnySetter public void unknown(String name,Object value) { throw new IllegalArgumentException(name); }
    }
    /** 一次叫起几道菜：都在同一桌（或同一张外带单），要么全部叫起，要么都不动；厨房每个出品站一张叫起单。 */
    public record BatchFireReq(@NotNull @Size(min=1,max=100) List<@Valid @NotNull FireItem> tasks) { }
    public record FireItem(@NotBlank @Size(max=32) String taskNo,
            @JsonDeserialize(using=CatalogRevisionDeserializer.class) @NotNull Long version) { }
    public record BatchFireVO(List<EventVO> events) {
        public BatchFireVO { events=List.copyOf(events); }
    }
    public record RemakeReq(@JsonDeserialize(using=CatalogRevisionDeserializer.class) @NotNull Long version,
            @JsonDeserialize(using=SalesRestrictionPolicy.DecimalDeserializer.class) @NotNull BigDecimal qty,
            @NotBlank @Size(max=255) String reason) {
        @JsonAnySetter public void unknown(String name,Object value) { throw new IllegalArgumentException(name); }
    }
    /** 报损几份就重做几份；{@code reason} 两条记录都写它 */
    public record LossRemakeReq(@NotBlank @Size(max=32) String taskNo,
            @JsonDeserialize(using=CatalogRevisionDeserializer.class) @NotNull Long version,
            @JsonDeserialize(using=SalesRestrictionPolicy.DecimalDeserializer.class) @NotNull BigDecimal qty,
            @NotBlank @Size(max=255) String reason) {
        @JsonAnySetter public void unknown(String name,Object value) { throw new IllegalArgumentException(name); }
    }
    public record HandoverLine(@NotBlank String foodLineNo,
            @JsonDeserialize(using=SalesRestrictionPolicy.DecimalDeserializer.class) @NotNull BigDecimal qty) { }
    public record HandoverReq(@NotBlank String kind, @NotNull List<HandoverLine> lines,
            @NotBlank @Size(max=255) String reason, @Size(max=64) String recipientNo,
            @Size(max=128) String recipientRef) {
        public HandoverReq(String kind,List<HandoverLine> lines,String reason) {
            this(kind,lines,reason,null,null);
        }
        public HandoverReq { if (lines!=null) lines=List.copyOf(lines); }
        @JsonAnySetter public void unknown(String name,Object value) { throw new IllegalArgumentException(name); }
    }
    public record PackingReq(@NotNull List<HandoverLine> lines,@NotBlank @Size(max=255) String reason) {
        public PackingReq { if (lines!=null) lines=List.copyOf(lines); }
        @JsonAnySetter public void unknown(String name,Object value) { throw new IllegalArgumentException(name); }
    }
    /** Immutable physical custody evidence; no field claims original core fulfillment completion. */
    public record CustodyReceiptVO(String operationNo,String entityNo,String storeNo,String batchNo,
            String orderNo,String storeOrderNo,String bindingNo,Long bindingVersion,Long batchVersion,
            String frozenRequestHash,String action,String kind,
            List<HandoverLine> lines,List<CustodySourceLine> sources,String recipientNo,
            String recipientRef,String actorNo,String recordedAt,boolean complete,boolean coreDeliveryPending) {
        public CustodyReceiptVO { lines=List.copyOf(lines); }
    }
    public record CustodySourceLine(String foodLineNo,String sourceLineRef,List<CoreLineScope> originalLines,
            List<KitchenTaskScope> tasks) { }
    public record CoreLineScope(String allocationNo,Long orderItemId,String sourceComponentRef,
            BigDecimal originalQty,String unit,String coreSnapshotHash,Long version) { }
    public record KitchenTaskScope(String taskNo,String componentNo,String stationNo,String taskRole,
            long routeVersion,long version) { }
    public record HandoverVO(String operationNo,String batchNo,String status,boolean deliveryPending,
            String coreDeliveryRef) { }
    public record CourseReq(@NotBlank @Size(max=64) String name, @NotNull Integer sequenceNo) { }
    public record CourseActionReq(@JsonDeserialize(using=CatalogRevisionDeserializer.class) @NotNull Long version,
            @NotBlank String action,@Size(max=255) String reason,List<String> seatNos) {
        public CourseActionReq { if (seatNos!=null) seatNos=List.copyOf(seatNos); }
    }
    public record CourseFireReq(@JsonDeserialize(using=CatalogRevisionDeserializer.class) @NotNull Long version,
            @NotNull @Size(max=100) List<@NotBlank String> seatNos) { }
    /** 固定路径的道次接口（TDD-餐饮分道上菜）；门店取登录的当前门店。 */
    public record CreateCourseReq(@NotBlank @Size(max=32) String checkNo, @NotBlank @Size(max=64) String name,
            @NotNull Integer sequenceNo) { }
    public record ListCoursesReq(@NotBlank @Size(max=32) String checkNo) { }
    /** {@code action}：HOLD 等叫、FIRE 叫起、CLOSE 关掉（要菜都上完）；{@code seatNos} 只叫起几个座位，关掉时不能带。 */
    public record UpdateCourseReq(@NotBlank @Size(max=32) String courseNo,
            @JsonDeserialize(using=CatalogRevisionDeserializer.class) @NotNull Long version,
            @NotBlank String action,@Size(max=255) String reason,@Size(max=100) List<@NotBlank String> seatNos) { }
    public record CourseVO(String courseNo, String checkNo, String name, int sequenceNo, String status,long version) { }
    /**
     * @param title 菜名；{@code specText} 规格，{@code optionText} 顾客选的口味与加料，{@code tableLabel} 桌号。
     *     这四项只有厨显的队列会带，查不到或不在桌上就是空
     * @param urgeCount 催过几次，{@code lastUrgedAt} 最近一次；没催过是 0 与空。
     *     也只有厨显的队列会查，按批次读的（退菜、核销）固定是 0 与空
     */
    public record TaskVO(String taskNo, String ticketNo, String batchNo, String foodLineNo, String componentNo,
            String stationNo, String taskRole, long routeVersion, BigDecimal qty, BigDecimal makingQty,
            BigDecimal readyQty, BigDecimal servedQty, BigDecimal voidQty, String status,
            String seatNo, String courseNo, long version, String ticketKind, String originalTicketNo,
            String title, String specText, String optionText, String tableLabel,
            int urgeCount, Instant lastUrgedAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) String componentTitle,
            @JsonInclude(JsonInclude.Include.NON_NULL) String componentOptionText,
            @JsonInclude(JsonInclude.Include.NON_NULL) List<String> bundleItems,
            @JsonInclude(JsonInclude.Include.NON_NULL) BigDecimal bundleQty) {
        /** 没查催菜的 */
        public TaskVO(String taskNo, String ticketNo, String batchNo, String foodLineNo, String componentNo,
                String stationNo, String taskRole, long routeVersion, BigDecimal qty, BigDecimal makingQty,
                BigDecimal readyQty, BigDecimal servedQty, BigDecimal voidQty, String status,
                String seatNo, String courseNo, long version, String ticketKind, String originalTicketNo,
                String title, String specText, String optionText, String tableLabel) {
            this(taskNo, ticketNo, batchNo, foodLineNo, componentNo, stationNo, taskRole, routeVersion, qty, makingQty,
                    readyQty, servedQty, voidQty, status, seatNo, courseNo, version, ticketKind, originalTicketNo,
                    title, specText, optionText, tableLabel, 0, null, null, null, null, null);
        }

        public TaskVO urged(int count, Instant last) {
            return new TaskVO(taskNo, ticketNo, batchNo, foodLineNo, componentNo, stationNo, taskRole, routeVersion,
                    qty, makingQty, readyQty, servedQty, voidQty, status, seatNo, courseNo, version, ticketKind,
                    originalTicketNo, title, specText, optionText, tableLabel, count, last, componentTitle, componentOptionText,
                    bundleItems, bundleQty);
        }

        /** 套餐里的一样：做的是哪样、口味、同一份的全部菜、几份套餐 */
        public TaskVO bundled(String dish, String tastes, List<String> items, BigDecimal sets) {
            return new TaskVO(taskNo, ticketNo, batchNo, foodLineNo, componentNo, stationNo, taskRole, routeVersion,
                    qty, makingQty, readyQty, servedQty, voidQty, status, seatNo, courseNo, version, ticketKind,
                    originalTicketNo, title, specText, optionText, tableLabel, urgeCount, lastUrgedAt, dish, tastes,
                    items, sets);
        }
    }
    public record EventVO(String eventNo, String taskNo, String action, BigDecimal qty, String reason,
            String inventoryDocNo) { }
    public record TicketVO(String ticketNo, String batchNo, String kind, String originalTicketNo,
            String status, List<TaskVO> tasks) { }
}
