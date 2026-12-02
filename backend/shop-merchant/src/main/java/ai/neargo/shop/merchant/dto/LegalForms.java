package ai.neargo.shop.merchant.dto;

import java.util.Map;

/**
 * 主体形态对外只有三个值（09-API设计 §2）：{@code ENTERPRISE} 企业 / {@code INDIVIDUAL} 个体户（行号）/
 * {@code NATURAL_PERSON} 自然人。写入只收这三个；读时把库里残留的旧值映射过来，pocket 两种都认，迁完后去掉兼容。
 *
 * <p>映射依据 {@code sys_legal_form}：{@code ENTERPRISE} 的旧名是 {@code COMPANY}；{@code INDIVIDUAL} 的旧名是
 * {@code INDIVIDUAL_BIZ}，入驻表单里的 {@code SOLE}（独资 / 行号）同属这一档；{@code MICRO}（小微）已整体改名为
 * {@code NATURAL_PERSON}，它的旧名是 {@code PERSONAL}。
 */
public final class LegalForms {

    /** 写入时接受的值，给 Bean Validation 的 {@code @Pattern} 用 */
    public static final String WRITABLE = "ENTERPRISE|INDIVIDUAL|NATURAL_PERSON";

    private static final Map<String, String> LEGACY = Map.of(
            "COMPANY", "ENTERPRISE",
            "SOLE", "INDIVIDUAL",
            "INDIVIDUAL_BIZ", "INDIVIDUAL",
            "PERSONAL", "NATURAL_PERSON",
            "MICRO", "NATURAL_PERSON");

    private LegalForms() {
    }

    /** 读侧：旧值换成新值，其余原样（含空） */
    public static String read(String stored) {
        return stored == null ? null : LEGACY.getOrDefault(stored, stored);
    }
}
