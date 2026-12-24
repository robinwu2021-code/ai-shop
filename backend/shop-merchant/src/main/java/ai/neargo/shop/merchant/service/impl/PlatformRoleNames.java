package ai.neargo.shop.merchant.service.impl;

import ai.neargo.shop.common.Messages;
import java.util.Locale;

/** 平台内置岗位的名称按语言给：库里只存简体，台湾店要看到繁体（X42） */
final class PlatformRoleNames {

    /** 平台模板投影出来的共享岗位，角色码是它加模板码 */
    private static final String SHARED = "SYS_";

    private PlatformRoleNames() { }

    /**
     * @param stored 库里的名称。与平台原名不同（运营改过名）、没有词条的，原样返回
     */
    static String shown(String roleCode, String stored) {
        String key = "role.platform." + (roleCode.startsWith(SHARED) ? roleCode.substring(SHARED.length()) : roleCode)
                .toLowerCase(Locale.ROOT);
        return Messages.get(Locale.SIMPLIFIED_CHINESE, key).equals(stored) ? Messages.get(key) : stored;
    }
}
