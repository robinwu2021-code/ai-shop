package ai.neargo.shop.food.dto;

import ai.neargo.shop.spi.inventory.MaterialCatalogFacts;
import ai.neargo.shop.food.policy.SalesRestrictionPolicy;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.util.List;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * Typed cart boundary keeps draft identities separate from authoritative quotes and orders.
 *
 * @param note 这道菜的备注（少辣、不要葱）；没有就不出现在 JSON 里，旧草稿与旧摘要不变
 */
public record OrderLineInput(
        @JsonDeserialize(using=MaterialCatalogFacts.TextDeserializer.class) String sourceLineRef,
        @JsonDeserialize(using=MaterialCatalogFacts.TextDeserializer.class) String menuNo,
        @JsonDeserialize(using=MaterialCatalogFacts.TextDeserializer.class) String menuItemNo,
        @JsonDeserialize(using=MaterialCatalogFacts.TextDeserializer.class) String menuRevisionNo,
        @JsonDeserialize(using=MaterialCatalogFacts.TextDeserializer.class) String goodsNo,
        @JsonDeserialize(using=MaterialCatalogFacts.TextDeserializer.class) String skuNo,
        @JsonDeserialize(using=SalesRestrictionPolicy.DecimalDeserializer.class) BigDecimal qty,
        @JsonDeserialize(using=MaterialCatalogFacts.TextDeserializer.class) String seatNo,
        @JsonDeserialize(using=MaterialCatalogFacts.TextDeserializer.class) String courseNo,
        List<CartSelectionInput> selections,
        List<CartBundleChoiceInput> bundleChoices,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @JsonDeserialize(using=MaterialCatalogFacts.TextDeserializer.class) String note) {
    public OrderLineInput(String sourceLineRef, String menuNo, String menuItemNo, String menuRevisionNo, String goodsNo,
            String skuNo, BigDecimal qty, String seatNo, String courseNo, List<CartSelectionInput> selections,
            List<CartBundleChoiceInput> bundleChoices) {
        this(sourceLineRef, menuNo, menuItemNo, menuRevisionNo, goodsNo, skuNo, qty, seatNo, courseNo, selections,
                bundleChoices, null);
    }
    @JsonAnySetter
    public void rejectUnknown(String name, Object value) { throw new IllegalArgumentException("Unknown cart field"); }
    public OrderLineInput {
        if (selections != null) selections = List.copyOf(selections);
        if (bundleChoices != null) bundleChoices = List.copyOf(bundleChoices);
        note = note == null || note.isBlank() ? null : note.strip();
    }
}
