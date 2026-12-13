package ai.neargo.shop.merchant.service;

import java.util.Optional;

/**
 * 门店代码（pocket 19 号方案 §二）：{@code yymm}（台湾时间）+ 1000–9999 的全局序号，员工在本店绑定的设备上用
 * 「门店代码 + 员工编号 + 密码」登录。发放后不变、不回收。
 */
public interface StoreLoginCodes {

    /**
     * 给这家门店发门店代码；已有就原样返回。须在门店行已插入之后、同一事务里调用（建店事务回滚时游标不退回，只跳一个号）。
     *
     * @return 门店代码；当月 9000 个号全部用完时为空（记 ERROR、不抛错，建店照常，补偿任务下个月补上）
     */
    Optional<String> ensure(String storeNo);
}
