package ai.neargo.shop.food.policy;

import java.math.BigDecimal;
import java.util.List;
import java.util.regex.Pattern;

/** 厨房票（制作、加菜、退菜、催菜、叫起、换桌）与预结单、结账单上餐饮写的字，简体、繁体各一份；繁体给台湾、香港、澳门的店。 */
public record KitchenTicketWords(boolean traditional, String dineIn, String takeaway, String delivery,
        String orderNote, String gift, String storeOrder, String food) {
    private static final KitchenTicketWords SIMPLIFIED =
            new KitchenTicketWords(false, "堂食", "自取", "外送", "整单：", "赠送", "门店订单", "餐饮");
    private static final KitchenTicketWords TRADITIONAL =
            new KitchenTicketWords(true, "內用", "外帶", "外送", "整單：", "贈送", "門市訂單", "餐飲");
    private static final Pattern NUMBER = Pattern.compile("[0-9+]+");
    private static final Pattern CODE = Pattern.compile("\\p{ASCII}+");

    public static KitchenTicketWords of(boolean traditional) {
        return traditional ? TRADITIONAL : SIMPLIFIED;
    }

    /** 桌码怎么念：「5 號桌」「5+6 號桌」「A08 桌」；桌名本来就是中文的（包廂一）照写。 */
    public String table(String label) {
        if (NUMBER.matcher(label).matches()) return label + (traditional ? " 號桌" : " 号桌");
        return CODE.matcher(label).matches() ? label + " 桌" : label;
    }

    /** 套餐那行下面的小字：{@code together} 是这张票上同一份套餐印了几样，{@code others} 是别站做的。 */
    public String bundle(int together, BigDecimal sets, List<String> others) {
        String rest = String.join(" · ", others);
        String count = sets.compareTo(BigDecimal.ONE) > 0 ? " " + sets.toPlainString() + " 份" : "";
        if (together < 2) return "套餐" + count + (rest.isEmpty() ? "" : "：" + rest);
        return "同一份套餐" + (count.isEmpty() ? "" : "，共" + count)
                + (rest.isEmpty() ? "" : (traditional ? "，還有：" : "，还有：") + rest);
    }

    /** 从哪桌换到哪桌：「5 → 8 號桌」；中文桌名照写，如「包廂一 → 5 號桌」。 */
    public String move(String from, String to) {
        return (CODE.matcher(from).matches() ? from : table(from)) + " → " + table(to);
    }
}
