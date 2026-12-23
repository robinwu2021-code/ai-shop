package ai.neargo.shop.spi.user;

import java.util.List;
import java.util.Set;

/**
 * message → merchant：一条商家侧通知**该发给谁**。
 *
 * <p>只回答受众问题，不解释权限模型：调用方（消息编排）拿到的是 userNo 列表，
 * 角色→人怎么解析是 merchant 域的私事。角色码复用 B 端预置角色
 * （MANAGER/CLERK/PICKER/COURIER/CS），店主**始终包含** —— 小店最常见的形态是
 * 老板自己站柜台，没有任何子账号；一条「新订单」如果因为没配角色而没人收到，
 * 这个功能对大多数商家等于不存在。
 */
public interface MerchantStaffPort {

    /*
     * 预置角色码（与 B 端 mch_store_role 的取值一致）。放在 Port 上而不是让调用方
     * 引 merchant 域的实体常量 —— 那正是架构守卫要拦的跨域依赖。
     */
    String ROLE_MANAGER = "MANAGER";
    String ROLE_CLERK = "CLERK";
    String ROLE_CS = "CS";

    /**
     * 店主 + 在该商家任一门店持有给定角色之一的员工，去重后的 userNo 列表。
     *
     * @param roles 预置角色码集合（如 {@code Set.of("MANAGER", "CLERK")}）。
     *              空集合 = 只要店主
     * @return 商家不存在时给空列表 —— 通知的受众解析失败不该抛错拖住事件消费
     */
    List<String> staffUserNos(String entityNo, Set<String> roles);

    /**
     * 点名的人员 → 投递用的主体号，口径同 {@link #staffUserNos}（店主是登录号，员工是账号号）。
     * 行业按「人员」排班派工，不认识登录账号，这一步只在商家域换。
     *
     * @return 没关联账号、账号已停用、人员不属于该商家的，不在结果里
     */
    List<String> personnelUserNos(String entityNo, Set<String> personnelNos);

    /**
     * 店主本人的手机号 —— **短信专用**（TDD-来单四渠道与商家通知设置 §2.3）。
     *
     * <p>为什么单开一个方法而不是让调用方拿 {@link #staffUserNos} 再去查号：
     * 短信按条计费，扇给所有能看订单的员工等于按员工数翻倍。
     * 「只发店主」这条决定要在**受众解析这一层**就定死，
     * 而不是让每个调用点自己记得「这条只给第一个人」—— 那种约定一定会被下一个人改掉。
     *
     * @return 店主的登录手机号；没有店主、号为空、商家不存在都给空
     *         （通知的受众解析失败不该抛错拖住事件消费）
     */
    java.util.Optional<String> ownerPhone(String entityNo);
}
