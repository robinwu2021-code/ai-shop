package ai.neargo.shop.trade.policy;

import ai.neargo.auth.store.SubjectKind;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.Realm;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.auth.TokenStores;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.user.UserScopeFactsPort;

import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Objects;

/** 每次读取都重新核对当前登录的消费者会话与账号，不信调用方自报。 */
@Component
public class CurrentBuyerPolicy {
    private final TokenStores tokens;
    private final UserScopeFactsPort users;

    public CurrentBuyerPolicy(
            TokenStores tokens,
            UserScopeFactsPort users) {
        this.tokens = tokens;
        this.users = users;
    }

    /** Recheck the actual consumer session and active account outside any transaction. */
    public String requireCurrentBuyer() {
        outside();
        LoginUser current = SecurityUtils.requireUser();
        if (current.realm() != Realm.CONSUMER
                || current.subjectKind() != SubjectKind.USR
                || !"MAIN".equals(current.tenantNo())) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        String token =
                SecurityUtils.currentToken()
                        .filter(value -> !value.isBlank())
                        .orElseThrow(() -> BizException.of(ErrorCode.UNAUTHORIZED));
        LoginUser session =
                tokens.of(Realm.CONSUMER)
                        .get(token)
                        .orElseThrow(() -> BizException.of(ErrorCode.UNAUTHORIZED))
                        .user();
        if (session == null
                || session.realm() != Realm.CONSUMER
                || session.subjectKind() != SubjectKind.USR
                || !"MAIN".equals(session.tenantNo())
                || !Objects.equals(current.userNo(), session.userNo())) {
            throw BizException.of(ErrorCode.UNAUTHORIZED);
        }
        if (users.findActive("MAIN", current.userNo()).isEmpty()) {
            throw BizException.of(ErrorCode.UNAUTHORIZED);
        }
        return current.userNo();
    }

    private static void outside() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException(
                    "Buyer authorization requires no caller transaction");
        }
    }
}
