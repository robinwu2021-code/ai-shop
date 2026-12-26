package ai.neargo.shop.printing.center.template;

import tools.jackson.databind.JsonNode;

import java.util.Map;
import java.util.Set;

/**
 * 餐饮预结单、结账单上平台写的字：快照写了 {@code fields.locale=zh-Hant}（台湾、香港、澳门的店）才换成繁体。
 * 别的票、没写的票一个字都不变；门店自己改过的栏名不在对照里，照它写的印。
 */
final class FoodBillWords {
    private static final Set<String> SCENES = Set.of("PRE_BILL", "CHECKOUT");

    private static final Map<String, String> TRADITIONAL =
            Map.ofEntries(
                    Map.entry("预结单 · 未结账 · 非支付凭证", "預結單 · 未結帳 · 非付款憑證"),
                    Map.entry("餐饮结账凭证 · 已结清", "餐飲結帳憑證 · 已結清"),
                    Map.entry("来源单号", "來源單號"),
                    Map.entry("桌号", "桌號"),
                    Map.entry("桌号/取餐号", "桌號/取餐號"),
                    Map.entry("账单版本", "帳單版本"),
                    Map.entry("结账单", "結帳單"),
                    Map.entry("待结金额", "待結金額"),
                    Map.entry("应收", "應收"),
                    Map.entry("实收", "實收"),
                    Map.entry("业务时间", "業務時間"),
                    Map.entry("金额单位：", "金額單位："),
                    Map.entry("元（人民币）", "元（人民幣）"));

    private final boolean traditional;

    private FoodBillWords(boolean traditional) {
        this.traditional = traditional;
    }

    static FoodBillWords of(String scene, JsonNode data) {
        return new FoodBillWords(
                SCENES.contains(scene) && data.path("fields").path("locale").asText().equals("zh-Hant"));
    }

    boolean traditional() {
        return traditional;
    }

    String in(String text) {
        return traditional ? TRADITIONAL.getOrDefault(text, text) : text;
    }
}
