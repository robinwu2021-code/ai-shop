package ai.neargo.shop.paybridge;

import java.util.Map;

/**
 * 收款播报文案：按回执的市场 + 币种取 {@code shop.payment-collections.speech.entries} 的一项，套模板得出要念的句子，
 * 随 {@code payment.succeeded} 帧推给 App（TDD-收款播报与站内信拆分 2026-12-05 增量）。没有对应项时不带文案，App 不播。
 */
public final class PaymentCollectionSpeech {
    private static final String DIGITS = "零一二三四五六七八九";
    private static final String[] GROUP_UNITS = {"", "萬", "億", "兆"};

    private final PaymentCollectionProperties.Speech config;

    public PaymentCollectionSpeech(PaymentCollectionProperties.Speech config) {
        this.config = config;
    }

    /** {@code {text, locale, voice}}，或 null（配置里没有这个市场与币种）。 */
    public Map<String, String> forPayment(String market, String currency, long paidMinor) {
        if (market == null || currency == null) return null;
        for (var entry : config.getEntries()) {
            if (!entry.getMarket().equals(market) || !entry.getCurrency().equals(currency)) continue;
            String amount = switch (entry.getAmountStyle()) {
                case ZH_HANT_WORDS -> spokenAmount(paidMinor, entry.getCurrencyScale());
            };
            Map<String, String> out = new java.util.LinkedHashMap<>();
            out.put("text", entry.getTemplate().replace("{amount}", amount));
            out.put("locale", entry.getLocale());
            out.put("voice", entry.getVoice());
            return out;
        }
        return null;
    }

    /** 12000（2 位小数）→ 一百二十；1250 → 十二點五。 */
    static String spokenAmount(long minor, int scale) {
        long divisor = 1;
        for (int i = 0; i < scale; i++) divisor *= 10;
        String words = chineseNumber(minor / divisor);
        long fraction = minor % divisor;
        if (fraction == 0) return words;
        String digits = String.format("%0" + scale + "d", fraction).replaceAll("0+$", "");
        StringBuilder out = new StringBuilder(words).append('點');
        for (char d : digits.toCharArray()) out.append(DIGITS.charAt(d - '0'));
        return out.toString();
    }

    /** 120 → 一百二十，1005 → 一千零五，12 → 十二，10005 → 一萬零五。 */
    static String chineseNumber(long n) {
        if (n < 0) return Long.toString(n);
        if (n == 0) return "零";
        java.util.List<Integer> groups = new java.util.ArrayList<>();
        for (long rest = n; rest > 0; rest /= 10000) groups.add((int) (rest % 10000));
        if (groups.size() > GROUP_UNITS.length) return Long.toString(n);
        StringBuilder out = new StringBuilder();
        boolean skipped = false;
        for (int i = groups.size() - 1; i >= 0; i--) {
            int g = groups.get(i);
            if (g == 0) {
                skipped = true;
                continue;
            }
            if (out.length() > 0 && (g < 1000 || skipped)) out.append('零');
            skipped = false;
            out.append(group(g)).append(GROUP_UNITS[i]);
        }
        String text = out.toString();
        return text.startsWith("一十") ? text.substring(1) : text;
    }

    private static String group(int g) {
        int[] ds = {g / 1000, g / 100 % 10, g / 10 % 10, g % 10};
        String[] units = {"千", "百", "十", ""};
        StringBuilder out = new StringBuilder();
        boolean zero = false;
        for (int i = 0; i < 4; i++) {
            if (ds[i] == 0) {
                if (out.length() > 0) zero = true;
                continue;
            }
            if (zero) {
                out.append('零');
                zero = false;
            }
            out.append(DIGITS.charAt(ds[i])).append(units[i]);
        }
        return out.toString();
    }
}
