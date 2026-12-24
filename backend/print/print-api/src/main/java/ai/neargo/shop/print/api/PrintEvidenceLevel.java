package ai.neargo.shop.print.api;

import java.math.*;
import java.time.*;
import java.util.*;

public enum PrintEvidenceLevel {
    NONE,
    /** 打印机印完后回话确认（安卓代理直接连打印机时才能报，TDD-安卓打印代理）。 */
    DEVICE_CONFIRMED,
    PROVIDER_CONFIRMED,
    MANUAL_CONFIRMED,
    /** 门店代理已把整张票交出：电脑代理交给本机系统的打印队列，安卓代理送进打印机但没有收到回话；不证明已出纸，缺纸、卡纸要在店里看（TDD-本地代理连续打印）。 */
    QUEUE_ACCEPTED,
    /** 收银机本机兜底打印后自报（TDD-零售小票并入打印任务 §2.5）；不是服务端投递的结果。 */
    LOCAL_FALLBACK
}
