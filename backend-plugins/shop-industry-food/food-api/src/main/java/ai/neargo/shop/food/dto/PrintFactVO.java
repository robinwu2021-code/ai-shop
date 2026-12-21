package ai.neargo.shop.food.dto;

/**
 * 已冻结给打印中心的一张餐饮打印单据（TDD-餐饮点餐事件与旁路 P2a）。出不出纸、出几份由打印中心按门店策略与路由决定；
 * 补印、重打用打印中心自己的端点，按 {@code factNo} 找回这一张。
 */
public record PrintFactVO(String factNo, String sourceType, String sourceNo, String scene, String bizRevision) {
}
