package ai.neargo.shop.food.config;
import ai.neargo.shop.food.spi.FoodMaterialSource;
import ai.neargo.shop.food.port.LazyMaterialCatalogQueryPortImpl;
import ai.neargo.shop.spi.inventory.MaterialCatalogQueryPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.*;
@org.springframework.boot.autoconfigure.AutoConfiguration(before=FoodAutoConfiguration.class) @ConditionalOnFoodEnabled
@Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
public class FoodMaterialSourceConfiguration {
    @Bean FoodMaterialSource foodMaterialSource(ObjectProvider<MaterialCatalogQueryPort> catalog){
        MaterialCatalogQueryPort selected=new LazyMaterialCatalogQueryPortImpl(catalog);
        return ()->selected;
    }
}
