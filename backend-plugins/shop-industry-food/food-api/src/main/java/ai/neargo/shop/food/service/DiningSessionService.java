package ai.neargo.shop.food.service;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.dto.AuthorizeCartSessionReq;
import ai.neargo.shop.food.dto.CartSessionGrantVO;
import ai.neargo.shop.food.dto.DiningSessionTableVO;
import ai.neargo.shop.food.dto.DiningSessionVO;
import ai.neargo.shop.food.dto.OperationResultVO;
import ai.neargo.shop.food.dto.RevokeTableTokenReq;
import ai.neargo.shop.food.dto.RotateTableTokenReq;
import ai.neargo.shop.food.dto.SessionCommands;
import ai.neargo.shop.food.dto.SessionRejectionVO;
import ai.neargo.shop.food.dto.StartDiningSessionReq;
import ai.neargo.shop.food.dto.TableTokenVO;
import ai.neargo.shop.food.dto.WaitingSessionVO;
import java.util.List;

/** Table-scoped credentials never confer platform login or ownership of an existing check. */
public interface DiningSessionService {
    TableTokenVO rotateTableToken(String entity, String store, String table, String actor,
            RotateTableTokenReq req, String key);
    OperationResultVO revokeTableToken(String entity, String store, String table, String actor,
            RevokeTableTokenReq req, String key);
    DiningSessionTableVO resolveTableToken(String tableToken);
    DiningSessionVO startSession(String entity, String store, String buyer, StartDiningSessionReq req, String key);
    OperationResultVO endSession(String session, String accessToken, String buyer, String key);
    /**
     * 撤掉一张预点单名下还有效的顾客会话，返回撤了几条。预点单不在桌上之后由事件触发（清台、作废、付清关单）；
     * 可以重复调用，已撤的不再动。
     */
    int revokeCheckSessions(String entity, String store, String checkNo, String actor);
    /**
     * 店员确认入桌：把一个扫过码的会话挂到这张预点单上，并允许它用这张桌的购物车。
     * 预点单、占台只读不锁；会话行按版本号改，版本对不上就是冲突。
     */
    CartSessionGrantVO authorizeSession(String entity, String store, String checkNo, String actor,
            AuthorizeCartSessionReq req, String key);
    /** 本店扫了桌码、还没挂到预点单的会话，先到的在前；过期、已撤、不用授权的先付桌车会话不算。 */
    PageData<WaitingSessionVO> waitingSessions(String entity, String store, SessionCommands.WaitingList query);
    /** 店员拒绝入桌：会话作废，不能点菜也不能再授权；已拒绝过的返回同一结果。 */
    SessionRejectionVO rejectSession(String entity, String store, String actor, SessionCommands.Reject req, String key);
    /**
     * 首位扫码者开台（门店设定允许、先吃后付、桌上还没有预点单时）：用会话所在的桌开一张预点单，再把会话挂上去。
     * 分两步、各自可重试：开台走预点单服务原有的防重，挂会话是带条件的更新。
     */
    CartSessionGrantVO openCheck(String session, String accessToken, String buyer, int partySize, String key);
    /**
     * 给登录买家建一条不带桌的会话（自取、外送建车用），返回会话号；同一个键重复调用返回同一条。
     * 这条会话没有访问凭证可用，认的是登录买家本人；30 分钟过期。
     * 只有购物车服务在同一个进程里调，所以不走内部通道，远程实现不提供。
     */
    default String startBuyerSession(String entity, String store, String buyer, String key) {
        throw new UnsupportedOperationException("startBuyerSession is local to the food service");
    }
    /** 桌空出来后，撤掉这张桌上还没挂到预点单的会话，返回撤了几条；可以重复调用。 */
    /**
     * 先付桌车（TDD-餐饮先付堂食 §2.1）：这张桌上没过期、没撤、不挂预点单、能用桌车的会话号。
     * 购物车按这些会话号在自己的表里找同桌那辆车，不跨模块连表。只在餐饮服务进程内调。
     */
    default List<String> tableCartSessions(String entity, String store, String tableNo) {
        throw new UnsupportedOperationException("tableCartSessions is local to the food service");
    }

    /**
     * 先付换桌：新桌上原来扫了码的会话撤掉，原桌还没挂预点单的会话改到新桌。同一个操作号只做一次。
     * 只在餐饮服务进程内调。
     */
    default void moveUnseatedSessions(String entity, String store, String fromTableNo, String toTableNo,
            String actor, String operationNo) {
        throw new UnsupportedOperationException("moveUnseatedSessions is local to the food service");
    }

    int revokeUnseatedSessions(String entity, String store, String tableNo, String actor);
}
