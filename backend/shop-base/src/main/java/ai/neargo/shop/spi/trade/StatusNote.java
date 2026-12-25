package ai.neargo.shop.spi.trade;

import java.util.Map;

/**
 * 一条操作纪录说的话：代号、中文原文、可变参数。只能由 {@link OrderLogAction#note} 造，文字与代号因此不会各说各的。
 *
 * @param label  写进 {@code ord_status_log.label} 的原文；个别操作本来就不写文字，为空
 * @param params 参数名到原值；没有值的参数不出现
 */
public record StatusNote(OrderLogAction action, String label, Map<String, String> params) {

    /** 文字超过列宽的从末尾截掉；参数不截，仍是全文 */
    public StatusNote cut(int width) {
        return label == null || label.length() <= width ? this : new StatusNote(action, label.substring(0, width), params);
    }
}
