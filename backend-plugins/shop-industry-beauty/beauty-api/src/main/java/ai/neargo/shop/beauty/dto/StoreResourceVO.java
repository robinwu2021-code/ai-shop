package ai.neargo.shop.beauty.dto;

/** 门店的一个房间、座位或设备；{@code revision} 用于下一次修改。 */
public record StoreResourceVO(String resourceNo, String type, String name, int capacity, String status,
        long revision) {}
