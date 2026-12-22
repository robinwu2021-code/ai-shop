package ai.neargo.shop.food.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import ai.neargo.shop.spi.inventory.MaterialCatalogFacts;
import ai.neargo.shop.spi.product.CatalogRevisionDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;
import java.util.List;

/** One frozen typed dependency keeps publication identity and never reads mutable working children. */
public record CatalogDependencyVO(
        @JsonDeserialize(using=MaterialCatalogFacts.TextDeserializer.class) String revisionNo,
        @JsonDeserialize(using=MaterialCatalogFacts.TextDeserializer.class) String configKind,
        @JsonDeserialize(using=MaterialCatalogFacts.TextDeserializer.class) String configNo,
        @JsonDeserialize(using=CatalogRevisionDeserializer.class) Long revision,
        @JsonDeserialize(using=MaterialCatalogFacts.TextDeserializer.class) String contentHash,
        OptionGroupConfigVO optionGroup, CatalogModifierVO modifier, BundleConfigVO bundle, CatalogRecipeVO
                recipe, List<CatalogSpecValueVO> specValues,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<CatalogBundleSkuVO> bundleSkus) {
    public CatalogDependencyVO(String revisionNo, String configKind, String configNo, Long revision, String contentHash,
            OptionGroupConfigVO optionGroup, CatalogModifierVO modifier, BundleConfigVO bundle, CatalogRecipeVO recipe,
            List<CatalogSpecValueVO> specValues) {
        this(revisionNo, configKind, configNo, revision, contentHash, optionGroup, modifier, bundle, recipe,
                specValues, null);
    }
    public CatalogDependencyVO {
        if (specValues != null) specValues = List.copyOf(specValues);
        if (bundleSkus != null) bundleSkus = List.copyOf(bundleSkus);
    }
}
