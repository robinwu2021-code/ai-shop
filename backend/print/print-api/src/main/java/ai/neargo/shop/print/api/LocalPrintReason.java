package ai.neargo.shop.print.api;

/** 收银机为什么没等服务端任务、自己在本机打了这张票（TDD-零售小票并入打印任务 §2.5）。 */
public enum LocalPrintReason {
    /** 断网 */
    OFFLINE,
    /** 联着网，但在等待时限内没领到任务 */
    CLAIM_TIMEOUT,
    /** 服务端说这张单没有任务（门店没配路由或策略没开） */
    NO_JOB,
    /** 服务端指的那台打印机不可用 */
    PRINTER_FAULT
}
