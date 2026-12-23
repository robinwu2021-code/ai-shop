package ai.neargo.shop.food.api;

import ai.neargo.shop.spi.user.MerchantQueryPort;
import org.springframework.beans.factory.ObjectProvider;

import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 餐饮页面上「谁做的」显示姓名，都从这里查。记录里只存员工编号，读的时候才查，改名后显示新名字。
 */
public class FoodStaffNames {
    private final ObjectProvider<MerchantQueryPort> merchants;

    public FoodStaffNames(ObjectProvider<MerchantQueryPort> merchants) {
        this.merchants = merchants;
    }

    /** 员工编号 → 姓名；查不到的不在结果里，页面显示编号。编号可以有空的、重复的。 */
    public Map<String, String> of(String entityNo, Collection<String> staffNos) {
        var known = staffNos.stream().filter(Objects::nonNull).collect(Collectors.toSet());
        var port = merchants.getIfAvailable();
        return port == null || known.isEmpty() ? Map.of() : port.staffDisplayNames(entityNo, known);
    }
}
