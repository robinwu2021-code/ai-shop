package ai.neargo.shop.food.config;

import java.util.Collection;
import java.util.List;
import java.util.Set;

/** 餐饮专用 schema 凭证，不是 Flyway Bean，也不表示远程支付库存合同已经就绪。 */
public record FoodSchemaReady(boolean validated, String version, List<String> missingCapabilities,
        Set<String> absentOptionalTables) {
    public FoodSchemaReady {
        missingCapabilities = List.copyOf(missingCapabilities);
        absentOptionalTables = Set.copyOf(absentOptionalTables);
    }

    public FoodSchemaReady(boolean validated, String version, List<String> missingCapabilities) {
        this(validated, version, missingCapabilities, Set.of());
    }

    /** 这几张可选表都建了没有（启动时查过一次）。没建就是这个功能没开放，见 {@link FoodIndustryTables#OPTIONAL}。 */
    public boolean has(Collection<String> optionalTables) {
        return optionalTables.stream().noneMatch(absentOptionalTables::contains);
    }

    public boolean ready() {
        return validated && missingCapabilities.isEmpty();
    }

    public static FoodSchemaReady off() {
        return new FoodSchemaReady(false, null, List.of("food.migration.off"));
    }
}
