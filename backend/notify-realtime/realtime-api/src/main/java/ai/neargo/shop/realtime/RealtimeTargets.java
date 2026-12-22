package ai.neargo.shop.realtime;

/** 目标代码：送给谁、什么粒度（TDD-实时通知模块SSE §2.3.4）。一条通知只有一个目标，永远在「主体 + 门店」之内。 */
public final class RealtimeTargets {
    /** 门店所有设备（可用 clientCodes 收窄成「本店所有收银机」） */
    public static final String STORE = "STORE";
    /** 门店任一台设备：只一台收到（MESSAGE 抢收件箱） */
    public static final String STORE_ANY = "STORE_ANY";
    /** 特定设备 */
    public static final String DEVICE = "DEVICE";
    /** 订了特定工位的设备 */
    public static final String STATION = "STATION";
    /** 特定员工 / 用户 */
    public static final String USER = "USER";
    /** 特定顾客会话 */
    public static final String SESSION = "SESSION";
    /** 特定业务对象（{@code CHECK:<no>}、{@code TABLE:<no>}） */
    public static final String REF = "REF";

    private RealtimeTargets() {
    }
}
