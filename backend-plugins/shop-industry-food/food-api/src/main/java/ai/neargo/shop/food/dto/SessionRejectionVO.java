package ai.neargo.shop.food.dto;

/** 拒绝入桌的结果；同一会话重复拒绝得到同一份。 */
public record SessionRejectionVO(String sessionNo, long version, String status) {
}
