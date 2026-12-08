package ai.neargo.shop.print.api;

/**
 * 把当前登录者解析成打印操作者。由宿主实现（要读门店与权限），打印接口层只认这个接口，
 * 这样 print-web 不依赖商户模块。
 */
public interface PrintActorResolver {
    /** 商家端：当前门店的员工。没有本店打印权限时抛 {@code PrintFailure("print.forbidden")}。 */
    PrintActor merchant(String key);

    /** 运营端：按数据范围核对租户、主体、门店后返回。 */
    PrintOpsActor operator(String key, String tenant, String entity, String store);
}
