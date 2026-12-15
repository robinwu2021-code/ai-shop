package ai.neargo.shop.support;

import ai.neargo.shop.common.config.PlatformJdbcConfiguration;
import ai.neargo.shop.merchant.entity.MchLogin;
import ai.neargo.shop.merchant.entity.MchLoginCredential;
import ai.neargo.shop.merchant.service.MerchantLoginService;
import java.util.List;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 测试里「会员号当老板」的旧种子 → 商家登录人（TDD-商家端独立登录与员工帐号 W8）。
 *
 * <p>很多旅程先用 C 端登录拿会员号，再把它写进老板成员行（{@code mch_account.user_no}、
 * {@code mch_entity.owner_user_no}），最后用同一个手机登 B 端。商家端独立后，B 端只认
 * {@code mch_login}，这两个号不再是同一个。这里在 B 端登录前做一次<b>与生产迁移脚本 39 相同</b>的事：
 * 这个手机的会员号名下的成员行与主体，挂到这个手机的全局登录人上（没有就建一个）。
 * 于是测试库的形状与迁移后的生产库一致，而产品代码一行会员表都不读。
 */
public final class LegacyOwnerBridge {

    private LegacyOwnerBridge() {
    }

    public static void link(MockMvc mvc, String phone) {
        ApplicationContext ctx = mvc.getDispatcherServlet().getWebApplicationContext();
        if (ctx == null) return;
        var logins = ctx.getBeanProvider(MerchantLoginService.class).getIfAvailable();
        if (logins == null || !ctx.containsBean(PlatformJdbcConfiguration.PLATFORM_JDBC_TEMPLATE)) return;
        var jdbc = ctx.getBean(PlatformJdbcConfiguration.PLATFORM_JDBC_TEMPLATE, JdbcTemplate.class);
        String e164 = ai.neargo.shop.common.PhoneRegions.e164(phone).orElse(null);
        if (e164 == null) return;
        List<String> users = jdbc.queryForList(
                "SELECT user_no FROM usr_account WHERE phone IN (?,?) AND deleted=0"
                        + " UNION SELECT user_no FROM usr_identity WHERE identity_type='PHONE' AND identity_value IN (?,?)",
                String.class, phone, e164, phone, e164);
        if (users.isEmpty()) return;
        String marks = String.join(",", users.stream().map(u -> "?").toList());
        Object[] args = users.toArray();
        Object[] twice = new Object[args.length * 2];
        System.arraycopy(args, 0, twice, 0, args.length);
        System.arraycopy(args, 0, twice, args.length, args.length);
        int rows = jdbc.queryForObject("SELECT COUNT(*) FROM mch_account WHERE (user_no IN (" + marks + ")"
                + " OR login_no IN (" + marks + ")) AND deleted=0", Integer.class, twice);
        int entities = jdbc.queryForObject("SELECT COUNT(*) FROM mch_entity WHERE owner_user_no IN (" + marks + ")"
                + " OR owner_login_no IN (" + marks + ")", Integer.class, twice);
        if (rows == 0 && entities == 0) return;
        String market = jdbc.queryForList("SELECT market FROM usr_account WHERE user_no IN (" + marks + ")"
                + " AND market IS NOT NULL", String.class, args).stream().findFirst().orElse(null);
        MchLogin login = logins.findByCredential(MchLoginCredential.GLOBAL, MchLoginCredential.PHONE, phone)
                .orElseGet(() -> {
                    var created = logins.createGlobal(null, MchLoginCredential.PHONE, phone, "MIGRATED", market);
                    logins.setContact(created.getLoginNo(), MchLoginCredential.PHONE, phone, true);
                    return created;
                });
        String no = login.getLoginNo();
        Object[] withNo = new Object[twice.length + 1];
        withNo[0] = no;
        System.arraycopy(twice, 0, withNo, 1, twice.length);
        // 会员号是旧种子的真源（grantOwner 常改写已有的老板行）：login_no 一律跟着它。
        // 会员端 /mp/merchant/apply（W6 删除）审核后把会员号写进了 login_no / owner_login_no：一并换掉
        jdbc.update("UPDATE mch_account SET login_no=? WHERE user_no IN (" + marks + ") OR login_no IN (" + marks + ")", withNo);
        jdbc.update("UPDATE mch_entity SET owner_login_no=? WHERE owner_user_no IN (" + marks + ")"
                + " OR owner_login_no IN (" + marks + ")", withNo);
        jdbc.update("UPDATE mch_entity_apply SET applicant_login_no=? WHERE user_no IN (" + marks + ")"
                + " OR applicant_login_no IN (" + marks + ")", withNo);
        for (String user : users) {
            jdbc.update("UPDATE mch_group SET owner_actor_no=? WHERE owner_actor_no=?", "USER:" + no, "USER:" + user);
        }
    }
}
