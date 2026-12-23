package ai.neargo.shop.food.api;

import ai.neargo.shop.common.Messages;
import ai.neargo.shop.spi.merchant.StaffOperatorPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.MerchantStaffPort;
import org.springframework.beans.factory.ObjectProvider;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 餐饮页面上「谁做的」显示姓名，都从这里查。记录里只存员工编号，读的时候才查，改名后显示新名字。
 * 老板开店时常常没填姓名，显示「店主」（跟着请求的语言）；员工没填的照旧查不到。
 */
public class FoodStaffNames {
    private static final String OWNER = "auth.identity.role.owner";

    private final ObjectProvider<MerchantQueryPort> merchants;
    private final ObjectProvider<MerchantStaffPort> staff;
    private final ObjectProvider<StaffOperatorPort> operators;

    public FoodStaffNames(ObjectProvider<MerchantQueryPort> merchants, ObjectProvider<MerchantStaffPort> staff,
            ObjectProvider<StaffOperatorPort> operators) {
        this.merchants = merchants;
        this.staff = staff;
        this.operators = operators;
    }

    /** 员工编号 → 姓名；查不到的不在结果里，页面显示编号。编号可以有空的、重复的。 */
    public Map<String, String> of(String entityNo, Collection<String> staffNos) {
        var known = staffNos.stream().filter(Objects::nonNull).collect(Collectors.toSet());
        var port = merchants.getIfAvailable();
        if (port == null || known.isEmpty()) return Map.of();
        var names = new HashMap<>(port.staffDisplayNames(entityNo, known));
        var roles = staff.getIfAvailable();
        if (roles == null || names.keySet().containsAll(known)) return names;
        // 不点名任何角色，就只回店主的登录号；记录里可能是登录号，也可能是他的员工号，两种都认
        var accounts = operators.getIfAvailable();
        roles.staffUserNos(entityNo, Set.of()).stream()
                .flatMap(login -> Stream.of(login, accounts == null ? login : accounts.staffNo(entityNo, login, false)))
                .filter(Objects::nonNull).filter(known::contains)
                .forEach(owner -> names.putIfAbsent(owner, Messages.get(OWNER)));
        return names;
    }
}
