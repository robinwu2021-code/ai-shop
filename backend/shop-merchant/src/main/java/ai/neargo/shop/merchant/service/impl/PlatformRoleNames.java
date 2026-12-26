package ai.neargo.shop.merchant.service.impl;

import ai.neargo.shop.common.Messages;
import java.util.Locale;
import java.util.Map;

/** 平台内置岗位的名称按语言给：库里只存简体，台湾店要看到繁体（X42） */
final class PlatformRoleNames {

    /** 平台模板投影出来的共享岗位，角色码是它加模板码 */
    private static final String SHARED = "SYS_";

    /** 平台自己的脚本起过的别的名字：{@code 18-role-p0.sql} 把 PICKER 写成「仓管」，模板里是「理货员」 */
    private static final Map<String, String> ALIASES = Map.of("role.platform.picker", "仓管");

    private PlatformRoleNames() { }

    /**
     * @param stored 库里的名称。不是平台起的（运营改过名）、没有词条的，原样返回
     */
    static String shown(String roleCode, String stored) {
        String key = "role.platform." + (roleCode.startsWith(SHARED) ? roleCode.substring(SHARED.length()) : roleCode)
                .toLowerCase(Locale.ROOT);
        boolean platform = Messages.get(Locale.SIMPLIFIED_CHINESE, key).equals(stored)
                || stored != null && stored.equals(ALIASES.get(key));
        return platform ? Messages.get(key) : stored;
    }
}
