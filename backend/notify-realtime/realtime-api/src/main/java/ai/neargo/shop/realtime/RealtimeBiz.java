package ai.neargo.shop.realtime;

/** 业务代码：推什么（TDD-实时通知模块SSE §2.3.2）。唯一声明处是 {@code realtime-registry.json}。 */
public final class RealtimeBiz {
    public static final String FOOD_KITCHEN = "FOOD_KITCHEN";
    public static final String FOOD_STATION = "FOOD_STATION";
    public static final String FOOD_QUEUE = "FOOD_QUEUE";
    public static final String FOOD_TABLE = "FOOD_TABLE";
    /** 沽清、限量变了，各端重新拉菜单 */
    public static final String FOOD_MENU = "FOOD_MENU";
    public static final String FOOD_NOTICE = "FOOD_NOTICE";
    public static final String FOOD_VOICE = "FOOD_VOICE";
    /** 门店提醒，带内容（{@code FOOD_NOTICE} 只是「来领」的信号，给没换版的端） */
    public static final String FOOD_REMINDER = "FOOD_REMINDER";
    /** 工位呼叫的语音，带内容 */
    public static final String FOOD_STATION_CALL = "FOOD_STATION_CALL";
    /** 外带做好，叫顾客来取 */
    public static final String FOOD_PICKUP_CALL = "FOOD_PICKUP_CALL";
    public static final String PRINT_JOB = "PRINT_JOB";
    /** 给门店端的通知消息（文本 + 可选语音），任一域都可以发 */
    public static final String STORE_MESSAGE = "STORE_MESSAGE";
    public static final String MSG_UNREAD = "MSG_UNREAD";
    /** 收款播报：只占位，本期不经本模块 */
    public static final String PAY_COLLECTION = "PAY_COLLECTION";

    private RealtimeBiz() {
    }
}
