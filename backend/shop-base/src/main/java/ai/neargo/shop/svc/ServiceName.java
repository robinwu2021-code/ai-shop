package ai.neargo.shop.svc;

/**
 * 进程名。<b>这个列表就是「系统由哪几个进程组成」的答案。</b>
 *
 * <p>用常量而不是字符串字面量：拼错一个字母的表现是
 * {@code ServiceLocator} 返回空，而调用方多半会把它当成「对方没起来」——
 * 那会让人去查一个根本没问题的服务。
 */
public final class ServiceName {

    /** 主应用：三端 controller、订单、商品、商家 …… 也是 {@code /internal} 的提供方 */
    public static final String PLATFORM = "PLATFORM";

    /** 支付域独立形态（形态 B）。内嵌形态下不存在这个进程 —— 那时调用走进程内 */
    public static final String PAY = "PAY";

    /** 定时任务调度器。它<b>不接受调用</b>，只调别人；列在这里是为了名字统一 */
    public static final String JOB = "JOB";

    /** 餐饮独立进程；三端用户入口仍在PLATFORM。 */
    public static final String FOOD = "FOOD";

    /** 统一渠道独立进程；集成形态可显式将其定位到PLATFORM。 */
    public static final String COMMERCE = "COMMERCE";

    /** 美业独立内部业务进程；公开入口仍在PLATFORM。 */
    public static final String BEAUTY = "BEAUTY";

    /** 库存（进销存）独立服务；同进程过渡期不存在这个进程。地址与凭证仍读 {@code shop.inventory.service.*}（TDD-网关层与统一权限 §2.22） */
    public static final String INVENTORY = "INVENTORY";

    /** 审批与工单服务 OpsKit（独立仓库、独立部署；TDD-OpsKit审批对接）。运营端审批页面经网关透传到它，Nacos 服务名 {@code opskit} */
    public static final String OPSKIT = "OPSKIT";

    /** 商城服务（独立仓库、独立部署）。地址经 Nacos 服务名 {@code platstore} 取得 */
    public static final String PLATSTORE = "PLATSTORE";

    private ServiceName() {
    }
}
