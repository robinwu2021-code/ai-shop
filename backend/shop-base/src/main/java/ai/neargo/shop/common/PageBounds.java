package ai.neargo.shop.common;

/**
 * 一页取多少条、从第几页取，都从这里夹取，不要在接口里各写一份 {@code Math.min}。
 *
 * <p>口径只有一种：没传用默认；小于 1 取 1（与 {@code FlooredPaginationInterceptor} 兜底一致，
 * 不当成「不分页」，也不当成「没传」）；大于上限取上限。上限由各接口自己定。
 *
 * <p>要让调用方知道自己传错了的接口，用 {@code @Min} / {@code @Max} 拒绝，不用这里。
 */
public final class PageBounds {

    /** 原先没有上限的后台列表统一用这个数：三端与 pocket 现有调用最多传 200 */
    public static final int LIST_MAX = 200;

    private PageBounds() {
    }

    /** 每页条数；默认值已经由 {@code @RequestParam(defaultValue)} 给出时用 */
    public static int size(int requested, int max) {
        return Math.clamp(requested, 1, max);
    }

    /** 每页条数；默认值已经由 {@code @RequestParam(defaultValue)} 给出时用 */
    public static long size(long requested, int max) {
        return Math.clamp(requested, 1, max);
    }

    /** 每页条数，可能没传 */
    public static int size(Integer requested, int defaultSize, int max) {
        return size(requested == null ? defaultSize : requested, max);
    }

    /** 每页条数，可能没传 */
    public static long size(Long requested, int defaultSize, int max) {
        return size(requested == null ? defaultSize : requested, max);
    }

    /** 页码，从 1 起。封顶到 int 范围，后面算偏移量（页码 × 条数）不会溢出 long */
    public static long page(long requested) {
        return Math.clamp(requested, 1, Integer.MAX_VALUE);
    }
}
