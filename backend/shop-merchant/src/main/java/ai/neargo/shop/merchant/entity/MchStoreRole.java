package ai.neargo.shop.merchant.entity;


/**
 * 子账号在某家门店的角色。<b>一人一店可多行</b>（V18 起）。
 *
 * <p>不做成「一个角色 + 一串门店」：那等于假设一个人在所有授权门店里是同一个角色。
 * 而「A 店店长、B 店店员」在夫妻店 + 分店的场景里是常态 —— 假设不成立时，
 * 只能给他建两个子账号，而那意味着切换登录，等于把多门店要解决的问题又还回去了。
 *
 * <p><b>V18 起一人一店可持有多个角色</b>，权限取并集。小店最常见的那种人是
 * 「站收银台的顺手把货送了」（店员 + 配送员）—— 一店一角色放不下他，
 * 硬要一人一角色，结果只会是「都给店长」，那等于没分。
 */
/**
 * 门店角色码（常量）。员工在门店上的角色记在授权表 {@code mch_grant} 的 ROLE 行里（原 {@code mch_store_role}，
 * TDD-平台基础库换表 第 2 步 G），读写走 {@code StoreRoleGrants}；这里只留角色码。
 */
public final class MchStoreRole {

    private MchStoreRole() {
    }

    /** 店长查看本店订单及班次。 */
    public static final String MANAGER = "MANAGER";
    /** 收银员负责建单、现金与本人交班。 */
    public static final String CLERK = "CLERK";
    public static final String ORDER_TAKER = "ORDER_TAKER";
    public static final String TECHNICIAN = "TECHNICIAN";
    public static final String PICKER = "PICKER";
    /** 仅本人配送任务，不能读取完整订单。 */
    public static final String COURIER = "COURIER";
    /** 商家客服，仅评价。平台客服使用独立体系。 */
    public static final String CS = "CS";

    /**
     * 预置的可授予角色。
     *
     * <p>⚠️ <b>V71 起它不再是「可授予角色的全集」</b> —— 商家可以自定义角色，
     * 能不能授由 {@code mch_role} 里有没有这一行决定（见 {@code grantStore}）。
     * 这个常量现在只用于种子与测试里指代七个预置角色。
     */
    public static final java.util.Set<String> GRANTABLE =
            java.util.Set.of(MANAGER, CLERK, ORDER_TAKER, PICKER, COURIER, CS, TECHNICIAN);

    /** 老板不在这张表里 —— 把它当角色授给别人等于凭空造一个第二老板 */
    public static final String OWNER_CODE = "OWNER";
}
