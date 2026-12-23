package ai.neargo.shop.spi.merchant;

import java.util.List;

/**
 * 一家店里能做某件事的在职的人。交易域派活时用它挑人，不必认识商家帐号表与角色表。
 *
 * <p>按权限码问而不是按岗位问：商家可以自建岗位，「配送员」这个名字靠不住，能不能做只看权限。
 */
public interface StoreStaffPort {

    /**
     * @param staffNo 员工号（{@code mch_account_no}），与 {@link StaffOperatorPort} 给的是同一个号；老板也一样
     * @param name    店员管理里填的显示名，没填时为空
     */
    record StoreStaff(String staffNo, String name) {}

    /**
     * @param merchantNo 主体（entity_no）
     * @param storeNo    门店；只在别的店有这个权限的人不算
     * @param permCode   权限码，取值见 {@code BizPerms}
     * @return 帐号在职、在这家店有这个权限的人；老板在内
     */
    List<StoreStaff> staffWith(String merchantNo, String storeNo, String permCode);
}
