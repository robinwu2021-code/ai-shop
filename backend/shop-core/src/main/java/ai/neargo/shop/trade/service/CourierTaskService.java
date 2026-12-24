package ai.neargo.shop.trade.service;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.trade.dto.OrderVO;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * 商家自送的配送任务：店长指派、改派、取消，店员开始配送、回报送达（TDD-自送配送任务指派）。
 *
 * <p>参数里的人一律是店员号（{@code mch_account_no}），老板也用他自己的店员号，不用登录号。
 */
public interface CourierTaskService {

    /**
     * 店员看到的一条待办。
     *
     * @param status     固定是订单的 {@code FULFILLING}：现有的 Pocket 靠它决定出不出「确认送达」，不能换成任务状态
     * @param taskStatus 任务自己的状态，取值见 {@link DeliveryTaskCodes.Status}
     * @param receiver   送到哪、找谁，与订单详情给的一样；没有看订单权限的店员不给
     */
    record Task(String storeOrderNo, String status, String taskStatus,
                @JsonInclude(JsonInclude.Include.NON_NULL) OrderVO.Receiver receiver) {}

    /** 店长看到的一条任务；时间是毫秒时间戳，没送达时 {@code deliveredAt} 为空；{@code receiver} 同 {@link Task} */
    record StoreTask(String taskNo, String storeOrderNo, String courierNo, String courierName, String status,
                     String assignedBy, Long assignedAt, Long deliveredAt,
                     @JsonInclude(JsonInclude.Include.NON_NULL) OrderVO.Receiver receiver) {}

    /** 可以指派的店员 */
    record Courier(String courierNo, String name) {}

    /** 当前主体、门店与操作人 */
    record Scope(String entity, String store, String operator) {}

    /** 指给这个人、订单还等着送的任务 */
    List<Task> tasks(String entity, String store, String actor);

    /** 出发配送：订单还没开始的话同时转履约中并通知顾客。重复调用不报错。 */
    void start(String entity, String store, String actor, String number);

    /** 回报送达：任务完成，订单在同一事务里转已完成。没点过开始也可以直接回报。 */
    void complete(String entity, String store, String actor, String number);

    /**
     * 指派或改派。同一个人重复指派返回原任务。
     *
     * @param replaceTaskNo 要换掉的任务号；这张单已经派给别人时必填，且必须是当前那一条，
     *                      否则两个店长同时派单时后一个会悄悄盖掉前一个
     */
    StoreTask assign(Scope scope, String number, String courierNo, String replaceTaskNo);

    /** 取消当前的指派，订单状态不退回。 */
    void cancel(Scope scope, String number);

    /** 全店的任务，新的在前。{@code number}、{@code status} 为空表示不筛。 */
    PageData<StoreTask> storeTasks(Scope scope, String number, String status, int page, int size);

    /** 本店能配送的在职店员 */
    List<Courier> couriers(Scope scope);
}
