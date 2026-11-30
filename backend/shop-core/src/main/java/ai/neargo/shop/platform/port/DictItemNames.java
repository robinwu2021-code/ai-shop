package ai.neargo.shop.platform.port;

import ai.neargo.shop.spi.dict.DictItem;
import java.util.LinkedHashMap;
import java.util.Map;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * {@code sys_dict_item.name_i18n} 的读写约定：键 {@code zh-CN} / {@code zh-TW} / {@code en}，缺的语言不写。
 * 字典的来源与维护入口都经这里，列的格式只在一处定义。
 */
public final class DictItemNames {

    private static final TypeReference<Map<String, String>> NAMES = new TypeReference<>() {
    };

    private DictItemNames() {
    }

    public static Map<String, String> parse(ObjectMapper json, String column) {
        return column == null ? Map.of() : json.readValue(column, NAMES);
    }

    public static String format(ObjectMapper json, String zhCn, String zhTw, String en) {
        var names = new LinkedHashMap<String, String>();
        names.put(DictItem.LANG_ZH_CN, zhCn);
        if (zhTw != null) names.put(DictItem.LANG_ZH_TW, zhTw);
        if (en != null) names.put(DictItem.LANG_EN, en);
        return json.valueToTree(names).toString();
    }
}
