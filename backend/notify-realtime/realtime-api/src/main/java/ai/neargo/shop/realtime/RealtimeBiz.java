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
    public static final String PRINT_JOB = "PRINT_JOB";
    /** 给门店端的通知消息（文本 + 可选语音），任一域都可以发 */
    public static final String STORE_MESSAGE = "STORE_MESSAGE";
    public static final String MSG_UNREAD = "MSG_UNREAD";
    /** 收款播报：只占位，本期不经本模块 */
    public static final String PAY_COLLECTION = "PAY_COLLECTION";

    private RealtimeBiz() {
    }
}
