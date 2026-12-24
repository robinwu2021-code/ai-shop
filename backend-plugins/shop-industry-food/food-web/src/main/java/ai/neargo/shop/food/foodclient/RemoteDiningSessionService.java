package ai.neargo.shop.food.foodclient;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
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
import ai.neargo.shop.food.service.DiningSessionService;
import ai.neargo.shop.food.spi.DiningSessionInternalApi;
import ai.neargo.shop.svc.ServiceName;
import ai.neargo.svc.client.ServiceCallException;
import ai.neargo.svc.client.ServiceCalls;
import java.util.function.Supplier;

/** No retries or fallback: a secret-issuing request may have committed before transport failure. */
public class RemoteDiningSessionService implements DiningSessionService {
    private final DiningSessionInternalApi api;
    public RemoteDiningSessionService(DiningSessionInternalApi api) { this.api=api; }
    @Override public TableTokenVO rotateTableToken(String e,String s,String t,String a,RotateTableTokenReq r,String k) {
        return invoke(() -> api.rotate(new DiningSessionInternalApi.RotateCommand(e,s,t,a,k,r)));
    }
    @Override public OperationResultVO revokeTableToken(String e,String s,String t,String a,RevokeTableTokenReq r,String k) {
        return invoke(() -> api.revoke(new DiningSessionInternalApi.RevokeCommand(e,s,t,a,k,r)));
    }
    @Override public DiningSessionTableVO resolveTableToken(String token) {
        return invoke(() -> api.resolve(new DiningSessionInternalApi.ResolveCommand(token)));
    }
    @Override public DiningSessionVO startSession(String e,String s,String b,StartDiningSessionReq r,String k) {
        return invoke(() -> api.start(new DiningSessionInternalApi.StartCommand(e,s,b,k,r)));
    }
    @Override public OperationResultVO endSession(String session,String token,String buyer,String key) {
        return invoke(() -> api.end(new DiningSessionInternalApi.EndCommand(session,token,buyer,key)));
    }
    @Override public CartSessionGrantVO authorizeSession(String e,String s,String check,String actor,
            AuthorizeCartSessionReq req,String key) {
        var result=invoke(() -> api.authorize(new DiningSessionInternalApi.AuthorizeCommand(e,s,check,actor,key,req)));
        // 回执必须是这次请求的那个会话、那张预点单，版本正好加一
        if(result==null || !check.equals(result.checkNo()) || !req.sessionNo().equals(result.sessionNo())
                || req.version()==null || result.version()==null || result.version()!=req.version()+1)
            throw new IllegalStateException("Invalid session receipt");
        return result;
    }
    @Override public PageData<WaitingSessionVO> waitingSessions(String e,String s,
            SessionCommands.WaitingList query) {
        return invoke(() -> api.waiting(new DiningSessionInternalApi.WaitingCommand(e,s,query)));
    }
    @Override public SessionRejectionVO rejectSession(String e,String s,String actor,SessionCommands.Reject req,
            String key) {
        return invoke(() -> api.reject(new DiningSessionInternalApi.RejectCommand(e,s,actor,key,req)));
    }
    @Override public CartSessionGrantVO openCheck(String session,String token,String buyer,int partySize,String key) {
        var result=invoke(() -> api.openCheck(
                new DiningSessionInternalApi.OpenCheckCommand(session,token,buyer,partySize,key)));
        if(result==null || !session.equals(result.sessionNo()) || result.checkNo()==null)
            throw new IllegalStateException("Invalid session receipt");
        return result;
    }
    @Override public int revokeUnseatedSessions(String e,String s,String table,String actor) {
        Integer revoked=invoke(() -> api.revokeUnseated(new DiningSessionInternalApi.RevokeUnseatedCommand(e,s,table,actor)));
        return revoked==null ? 0:revoked;
    }
    @Override public int revokeCheckSessions(String e,String s,String check,String actor) {
        Integer revoked=invoke(() -> api.revokeCheck(new DiningSessionInternalApi.RevokeCheckCommand(e,s,check,actor)));
        return revoked==null ? 0:revoked;
    }
    private <T> T invoke(Supplier<T> call) {
        try {
            return ServiceCalls.call(ServiceName.FOOD, call);
        } catch (ServiceCallException failure) {
            ErrorCode business = switch (failure.statusCode()) {
                case 400 -> ErrorCode.BAD_REQUEST;
                case 403 -> ErrorCode.FORBIDDEN;
                case 404 -> ErrorCode.NOT_FOUND;
                case 409 -> ErrorCode.CONFLICT;
                case 410 -> ErrorCode.FOOD_TABLE_CODE_INVALID;
                default -> null;
            };
            if (business != null) throw BizException.of(business);
            throw failure;
        }
    }
}
