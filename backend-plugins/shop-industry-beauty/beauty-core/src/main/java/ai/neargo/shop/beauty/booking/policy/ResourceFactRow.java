package ai.neargo.shop.beauty.booking.policy;

/** 联表后的资源事实，保留任职多重性，歧义由调用方拒绝。 */
public record ResourceFactRow(String resourceNo, String resourceType, String storeNo, String personnelNo,
        String name, int capacity, boolean openOccupied) {
}
