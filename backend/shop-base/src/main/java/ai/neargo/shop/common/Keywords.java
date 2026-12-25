package ai.neargo.shop.common;

import java.util.Locale;

/** 运营端列表的关键字匹配：条件列分散在几张表上、已经拼成 VO 之后再筛时用。 */
public final class Keywords {

    private Keywords() {
    }

    /** 关键字为空算命中；否则任一字段包含即命中，不分大小写。 */
    public static boolean hit(String keyword, String... fields) {
        if (keyword == null || keyword.isBlank()) {
            return true;
        }
        String kw = keyword.trim().toLowerCase(Locale.ROOT);
        for (String f : fields) {
            if (f != null && f.toLowerCase(Locale.ROOT).contains(kw)) {
                return true;
            }
        }
        return false;
    }
}
