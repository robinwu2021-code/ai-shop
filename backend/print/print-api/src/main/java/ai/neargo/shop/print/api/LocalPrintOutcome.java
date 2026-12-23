package ai.neargo.shop.print.api;

/** 本机打印回报在服务端的落点（TDD-零售小票并入打印任务 §2.5）。 */
public enum LocalPrintOutcome {
    /** 任务还没送出：由这次回报结束，记为本机已打 */
    RECORDED,
    /** 任务已有结局（服务端已出纸、已失败或已取消）：任务不动，只留一条记录 */
    TRACE_ONLY,
    /** 任务正在某台打印机上：已请求取消，留一条记录 */
    IN_FLIGHT,
    /** 这张单在服务端没有小票事实或没有任务：不记 */
    NO_JOB,
    /** 同一台设备的同一个本机键已经回报过：不记 */
    REPLAYED
}
