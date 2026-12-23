package ai.neargo.shop.food.service.support;

import ai.neargo.shop.spi.product.CatalogPriceSourcePort;
import ai.neargo.shop.spi.product.CatalogPriceSourcePort.MarketScope;

import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 门店提醒自带的文案，简体、繁体各一份；繁体给台湾、香港、澳门的店，其余用简体。 */
public final class NoticeTexts {
    private static final Logger LOG = LoggerFactory.getLogger(NoticeTexts.class);
    private static final Set<String> TRADITIONAL_MARKETS = Set.of("TW", "HK", "MO");
    private static final Pattern TABLE = Pattern.compile("\\{tableLabel}\\s*桌\\s*[，,：:]?\\s*");

    private record Text(String simplified, String traditional) {
        String in(boolean traditionalChinese) {
            return traditionalChinese ? traditional : simplified;
        }
    }

    /** 没设规则也要有人听见的几件事，键是「事件:动作」。 */
    private static final Map<String, Text> DEFAULTS = Map.of(
            "CUSTOMER_CALL:SERVICE", new Text("{tableLabel} 桌呼叫服务员", "{tableLabel} 桌呼叫服務員"),
            "CUSTOMER_CALL:URGE", new Text("{tableLabel} 桌催菜", "{tableLabel} 桌催菜"),
            "CUSTOMER_CALL:BILL", new Text("{tableLabel} 桌请求结账", "{tableLabel} 桌請求結帳"),
            "DINING_SETTLEMENT_CHANGED:CANCELLED",
                    new Text("{tableLabel} 桌结帐已取消，帐单重新打开", "{tableLabel} 桌結帳已取消，帳單重新打開"),
            "DINING_ORDER_CHANGED:RETURN_REQUEST",
                    new Text("{tableLabel} 桌申请退菜，请处理", "{tableLabel} 桌申請退菜，請處理"),
            "DINING_SERVICE_EVENT:READY", new Text("{tableLabel} 桌有菜做好，请上菜", "{tableLabel} 桌有菜做好，請上菜"),
            "FOOD_ORDER_EXCEPTION:OPENED", new Text("{tableLabel} 桌{kindText}，请处理", "{tableLabel} 桌{kindText}，請處理"));

    /** 订单异常的种类怎么念；前面有没有桌号都要念得通。 */
    private static final Map<String, Text> EXCEPTIONS = Map.of(
            "KITCHEN_OVERDUE", new Text("有单付款后很久没进厨房", "有單付款後很久沒進廚房"),
            "SHORTAGE_UNREFUNDED", new Text("有缺货的菜没能退款", "有缺貨的菜沒能退款"),
            "REFUNDED_ELSEWHERE", new Text("有单已在订单中心退款", "有單已在訂單中心退款"),
            "PREORDER_NOT_SENT", new Text("预点的菜没能送到厨房", "預點的菜沒能送到廚房"));
    private static final Text PICKUP_CALL = new Text("{callName}，您的餐好了，请取餐", "{callName}，您的餐點好了，請取餐");
    private static final Text OTHER_EXCEPTION = new Text("有订单异常", "有訂單異常");

    private NoticeTexts() {}

    public static boolean traditional(String market) {
        return market != null && TRADITIONAL_MARKETS.contains(market);
    }

    /** 查不到市场就用简体：提醒宁可字体不对，不能不响。 */
    public static boolean traditional(Supplier<CatalogPriceSourcePort> markets, String entity, String store) {
        try {
            var port = markets.get();
            return port != null && traditional(port.market(new MarketScope(entity, store)).market().market());
        } catch (RuntimeException unavailable) {
            LOG.warn("[餐饮] 查不到门店 {} 的市场，提醒用简体：{}", store, unavailable.toString());
            return false;
        }
    }

    /** 外带备齐叫号的默认文案；{@code {callName}} 是称呼，没有称呼时是「取餐号 1234」。 */
    public static String pickupCall(boolean traditional) {
        return PICKUP_CALL.in(traditional);
    }

    /** 没有称呼时怎么叫 */
    public static String pickupNumber(String callNo, boolean traditional) {
        return (traditional ? "取餐號 " : "取餐号 ") + callNo;
    }

    /** 这件事的默认文案；不需要默认提醒的回空。 */
    public static String byDefault(String eventType, String action, boolean traditional) {
        var text = DEFAULTS.get(eventType + ":" + action);
        return text == null ? null : text.in(traditional);
    }

    public static String exception(String kind, boolean traditional) {
        return EXCEPTIONS.getOrDefault(kind == null ? "" : kind, OTHER_EXCEPTION).in(traditional);
    }

    /** 这单没有桌：把「{tableLabel} 桌」连同后面的逗号、冒号一起去掉，不留半截的「桌」。 */
    public static String withoutTable(String template) {
        return TABLE.matcher(template).replaceAll("");
    }
}
