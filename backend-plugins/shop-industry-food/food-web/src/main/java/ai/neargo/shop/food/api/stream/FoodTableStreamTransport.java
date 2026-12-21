package ai.neargo.shop.food.api.stream;

import ai.neargo.shop.food.dto.CartAccess;

import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** 桌面的刷新通知流（TDD-餐饮点餐事件与旁路 P3）：只推「来刷新」与涉及的预点单、桌，不推业务数据。 */
public interface FoodTableStreamTransport {
    /** 顾客：只收自己这张预点单（没开单时这张桌）的变化。 */
    SseEmitter customer(CartAccess access);

    /** POS：收本店所有桌的变化。 */
    SseEmitter store(String entity, String store);
}
