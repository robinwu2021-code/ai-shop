package ai.neargo.shop.spi.trade;

import java.math.BigDecimal;
import java.util.List;

import ai.neargo.shop.spi.inventory.MaterialCatalogFacts;
import ai.neargo.shop.spi.product.CatalogRevisionDeserializer;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import tools.jackson.databind.annotation.JsonDeserialize;

/** Scoped original-source pickup verification; payment authorization and code assignment remain original-owner facts. */
public interface IndustryFulfillmentPort {
    /** 状态取值（零售域状态短值换值表）：只在这里写字面量，别处引用本常量。 */
    String BUYER_CONFIRM_PENDING = "BUYER_CONFIRM_PENDING";
    String HANDOVER_COMPLETE = "HANDOVER_COMPLETE";
    record Reference(Scope scope,PricingSourceRef source,String orderNo,String subOrderNo) {
        @JsonAnySetter public void unknown(String name,Object value) { throw new IllegalArgumentException(name); }
    }
    record VerifyPickup(Reference reference,String actorNo,
            @JsonDeserialize(using=CatalogRevisionDeserializer.class) long expectedVersion,
            @JsonDeserialize(using=MaterialCatalogFacts.TextDeserializer.class) String verifyCode) {
        @JsonAnySetter public void unknown(String name,Object value) { throw new IllegalArgumentException(name); }
        @Override public String toString() { return "IndustryPickupVerification[REDACTED]"; }
    }
    record ItemTarget(Long orderItemId,String sourceComponentRef,BigDecimal cumulativeQty,String unit) { }
    /**
     * @param kind     {@code PICKUP} 自提、{@code DINE_IN} 堂食上菜、{@code DELIVERY_HANDOVER} 交给骑手；
     *                 {@code STORE_VERIFY} 到店服务完成（取 {@code Fulfillments.STORE_VERIFY}，只用于到店服务单）
     * @param planHash 库存需求计划的哈希；到店服务不占库存、没有计划，必须为空
     * @param lines    每行累计完成到多少（不是这次新增多少）。到店服务单退掉的份数不用再做；剩下的在退款前就做完了时，
     *                 退款后用同样的累计数、新的幂等键再报一次，订单才会完成
     */
    record Fulfill(Reference reference,String actorNo,long expectedVersion,String kind,String sourceOperationRef,
            String planHash,String verifyCode,String recipientNo,String recipientRef,List<ItemTarget> lines) {
        public Fulfill {lines=List.copyOf(lines);}
        @Override public String toString() {return "IndustryPartialFulfillment[REDACTED]";}
    }
    record FulfilledLine(Long orderItemId,String sourceComponentRef,BigDecimal fulfilledQty,String unit) { }
    record Receipt(String fulfillmentNo,Reference reference,String status,String subOrderStatus,
            boolean requireBuyerConfirm,boolean pending,String inventoryReservationNo,String inventoryState,
            int inventoryLifecycleVersion,long subOrderVersion,List<FulfilledLine> lines) {
        public Receipt {lines=List.copyOf(lines);}
        public Receipt(String no,Reference ref,String status,String subStatus,boolean buyer,boolean pending,String reservation,String inventory,int lifecycle,long version) {
            this(no,ref,status,subStatus,buyer,pending,reservation,inventory,lifecycle,version,List.of());
        }
    }
    default Receipt fulfill(Fulfill command,String key) {throw new UnsupportedOperationException("Partial fulfillment unavailable");}
    Receipt verifyPickup(VerifyPickup command,String key);
    /** Query reconciles original issue evidence; it never creates a fresh inventory issue command. */
    Receipt query(Reference reference,String actorNo,String key);
}
