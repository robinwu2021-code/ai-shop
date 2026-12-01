package ai.neargo.commerce.api.access;

/** An admission failure aborts the actual business transaction. */
public final class AccessDenied extends RuntimeException {
    private final AccessStatus status;

    private final String nextAction;

    public AccessDenied(AccessDecision decision) {
        this(decision.status(), decision.nextAction());
    }

    public AccessDenied(AccessStatus status) {
        this(status, AccessDecision.nextActionFor(status));
    }

    /** 拒绝原因相同、但下一步不同的场合（例如没选门店 → SELECT_STORE），由主机给出明确的下一步 */
    public static AccessDenied withNextAction(AccessStatus status, String nextAction) {
        return new AccessDenied(status, nextAction);
    }

    /** 检查本身出了系统故障：仍按「检查不可用」拒绝，但带着原始异常，由宿主的统一异常入口记录 */
    public static AccessDenied unavailable(Throwable cause) {
        return new AccessDenied(AccessStatus.CHECK_UNAVAILABLE, AccessDecision.nextActionFor(AccessStatus.CHECK_UNAVAILABLE), cause);
    }

    private AccessDenied(AccessStatus status, String nextAction) {
        this(status, nextAction, null);
    }

    private AccessDenied(AccessStatus status, String nextAction, Throwable cause) {
        super(status.name(), cause);
        this.status = status;
        this.nextAction = nextAction;
    }

    public String nextAction() {
        return nextAction;
    }

    public AccessStatus status() {
        return status;
    }
}
