package ai.neargo.shop.food.mapper;

/**
 * 一道菜现在归哪张预点单，全部查询共用：份 → 单行归属 → 整批归属 → 下单时那张（TDD-餐饮赠菜合并与按份拆 §3.1）。
 * 别名固定：批次 {@code b}、菜 {@code l}、单行归属 {@code lm}、整批归属 {@code bm}、份 {@code p}。
 */
final class DishOwnership {
    private DishOwnership() { }

    /** 不看份：分过份的菜留在这桌的那部分 */
    static final String HOME = "COALESCE(lm.check_no,bm.check_no,b.check_no)";

    private static final String PORTION = "p.entity_no=l.entity_no AND p.food_line_no=l.food_line_no"
            + " AND p.status='ACTIVE' AND p.deleted=0";

    /** 要列出归属时接上它、取 {@link #OWNER}：分到几桌或分了几份的菜会有多行，调用方去重 */
    static final String JOIN_PORTIONS = " LEFT JOIN fnb_order_line_portion p ON " + PORTION;
    static final String OWNER = "COALESCE(p.check_no,lm.check_no,bm.check_no,b.check_no)";

    /** 只看归不归这张 {@code #{check}} 时用它，不会多行 */
    static final String HELD_BY_CHECK = "(EXISTS (SELECT 1 FROM fnb_order_line_portion p WHERE " + PORTION
            + " AND p.check_no=#{check}) OR " + HOME + "=#{check} AND NOT EXISTS"
            + " (SELECT 1 FROM fnb_order_line_portion p WHERE " + PORTION + "))";
    /** 同上，给 JDBC：两个问号都填帐单号 */
    static final String HELD_BY = HELD_BY_CHECK.replace("#{check}", "?");
}
