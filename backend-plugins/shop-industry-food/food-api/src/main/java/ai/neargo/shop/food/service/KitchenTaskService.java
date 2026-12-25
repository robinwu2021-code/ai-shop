package ai.neargo.shop.food.service;

import ai.neargo.shop.food.dto.KitchenContracts.BatchFireReq;
import ai.neargo.shop.food.dto.KitchenContracts.BatchFireVO;
import ai.neargo.shop.food.dto.KitchenContracts.CourseActionReq;
import ai.neargo.shop.food.dto.KitchenContracts.CourseReq;
import ai.neargo.shop.food.dto.KitchenContracts.CourseVO;
import ai.neargo.shop.food.dto.KitchenContracts.EventVO;
import ai.neargo.shop.food.dto.KitchenContracts.FrozenRoutes;
import ai.neargo.shop.food.dto.KitchenContracts.HandoverReq;
import ai.neargo.shop.food.dto.KitchenContracts.HandoverVO;
import ai.neargo.shop.food.dto.KitchenContracts.PackingReq;
import ai.neargo.shop.food.dto.KitchenContracts.CustodyReceiptVO;
import ai.neargo.shop.food.dto.KitchenContracts.LossRemakeReq;
import ai.neargo.shop.food.dto.KitchenContracts.RemakeReq;
import ai.neargo.shop.food.dto.KitchenContracts.TaskActionReq;
import ai.neargo.shop.food.dto.KitchenContracts.TaskVO;
import ai.neargo.shop.food.dto.KitchenContracts.TicketVO;
import java.util.List;

/** Shared embedded/remote kitchen boundary; caller must supply authenticated entity and store scope. */
public interface KitchenTaskService {
    FrozenRoutes freezeRoutes(String entity, String store, List<String> skus);
    TicketVO accepted(String entity, String store, String batch, String dispatchKey);

    /**
     * 给出的批次里，哪些还没有制作出品单（定时出品已登记的算有）。补做用：受理了却没进厨房的批次由调用方再调
     * {@link #accepted} 补建。只有本地实现提供。
     */
    default List<String> withoutMakeTicket(String entity, List<String> batches) {
        throw new UnsupportedOperationException();
    }
    List<TaskVO> queue(String entity, String store, String station, String batch);
    EventVO act(String entity, String store, String actor, String task, TaskActionReq req, String key);

    /** 一次叫起几道还在等叫的菜，全部叫起或都不动；不在同一桌（同一张外带单）的拒绝。 */
    BatchFireVO fire(String entity, String store, String actor, BatchFireReq req, String key);

    /**
     * 退菜单要的停做、报损。在调用方已开的行业事务里做（调用方拿着批次锁）；同一个键只做一次，重放回原来那条。
     * 只有本地实现提供。
     */
    default EventVO returnAct(String entity, String store, String actor, String task, TaskActionReq req, String key) {
        throw new UnsupportedOperationException();
    }

    /** 这些键里有没有已经做过的 {@link #returnAct}。只有本地实现提供。 */
    default boolean returnActed(String entity, String store, List<String> keys) {
        throw new UnsupportedOperationException();
    }

    /** 报损并开重做单，一个事务里做完：付清的桌只剩这道时，不会在中间转待清。 */
    TicketVO lossRemake(String entity, String store, String actor, LossRemakeReq req, String key);
    TicketVO remake(String entity, String store, String actor, String task, RemakeReq req, String key);
    HandoverVO handover(String entity,String store,String actor,String batch,HandoverReq req,String key);
    CustodyReceiptVO confirmPacking(String entity,String store,String actor,String batch,PackingReq req,String key);
    List<CustodyReceiptVO> custodyReceipts(String entity,String store,String batch);
    List<EventVO> events(String entity, String store, String task);
    CourseVO createCourse(String entity, String store, String actor, String check, CourseReq req, String key);
    List<CourseVO> courses(String entity, String store, String check);
    CourseVO actCourse(String entity, String store, String actor, String course, CourseActionReq req, String key);
}
