package ai.neargo.shop.food.service;

import ai.neargo.shop.food.dto.AuthorizeCartSessionReq;
import ai.neargo.shop.food.dto.CartSessionGrantVO;
import ai.neargo.shop.food.dto.DiningSessionTableVO;
import ai.neargo.shop.food.dto.DiningSessionVO;
import ai.neargo.shop.food.dto.OperationResultVO;
import ai.neargo.shop.food.dto.RevokeTableTokenReq;
import ai.neargo.shop.food.dto.RotateTableTokenReq;
import ai.neargo.shop.food.dto.StartDiningSessionReq;
import ai.neargo.shop.food.dto.TableTokenVO;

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
    /**
     * 首位扫码者开台（门店设定允许、先吃后付、桌上还没有预点单时）：用会话所在的桌开一张预点单，再把会话挂上去。
     * 分两步、各自可重试：开台走预点单服务原有的防重，挂会话是带条件的更新。
     */
    CartSessionGrantVO openCheck(String session, String accessToken, String buyer, int partySize, String key);
    /** 桌空出来后，撤掉这张桌上还没挂到预点单的会话，返回撤了几条；可以重复调用。 */
    int revokeUnseatedSessions(String entity, String store, String tableNo, String actor);
}
