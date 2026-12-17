package ai.neargo.commerce.starter.http;

import ai.neargo.commerce.api.common.ActorContext;
import ai.neargo.commerce.api.common.StoreRef;
import ai.neargo.commerce.api.mall.MallException;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;

/** Authorizes the caller here, then forwards the request unchanged; the mall service validates and executes it. */
abstract class MallHttpSupport {
    /** Store slot of operator calls that cover every store. */
    static final String TENANT = "_TENANT";

    final MallHttpContextPort context;
    final MallHttpEnvelopePort envelope;
    final MallHttpJson json = new MallHttpJson();
    private final MallHttpDispatchPort mall;
    private final OpsApprovalGatePort approvals;

    MallHttpSupport(MallHttpContextPort context, MallHttpEnvelopePort envelope, MallHttpDispatchPort mall) {
        this(context, envelope, mall, null);
    }

    MallHttpSupport(MallHttpContextPort context, MallHttpEnvelopePort envelope, MallHttpDispatchPort mall,
            OpsApprovalGatePort approvals) {
        this.context = context;
        this.envelope = envelope;
        this.mall = mall;
        this.approvals = approvals;
    }

    Object buyer(String store, String capability, byte[] body) {
        var buyer = context.buyer(store, capability);
        return mall.dispatch(new MallHttpDispatchPort.Call(buyer.actor(), buyer.store(), capability, body, false, null));
    }

    Object operator(String store, String capability, byte[] body) {
        var actor = context.operator(capability);
        return mall.dispatch(new MallHttpDispatchPort.Call(
                actor, new StoreRef(actor.tenantNo(), code(store)), capability, body, false, null));
    }

    Object operator(String capability, byte[] body) {
        var actor = context.operator(capability);
        return mall.dispatch(new MallHttpDispatchPort.Call(actor, null, capability, body, false, null));
    }

    /** Forwards a money action only once this exact proposal has been released by the approval gate. */
    Object approved(String action, ActorContext actor, String store, String capability, String order,
            String subject, Object proposal, String body) {
        var decision = approvals.decide(action, actor, code(store), code(order), subject, proposal);
        if (decision.held().isPresent()) return envelope.success(json.view(decision.held().get()));
        return mall.dispatch(new MallHttpDispatchPort.Call(actor, new StoreRef(actor.tenantNo(), code(store)),
                capability, body.getBytes(StandardCharsets.UTF_8), true, decision.approvalNo()));
    }

    static String code(String value) {
        if (value == null || !value.matches("[A-Za-z0-9_.:-]{1,64}"))
            throw new MallException("INVALID_REQUEST");
        return value;
    }

    @ModelAttribute
    public void canonical(HttpServletRequest request) {
        String path = request.getRequestURI();
        if (path.contains("%")
                || path.contains(";")
                || path.contains("\\")
                || path.contains("//")
                || path.contains("/./")
                || path.contains("/../")) throw new MallException("INVALID_REQUEST");
    }

    @ExceptionHandler(MallException.class)
    public ResponseEntity<Object> failure(MallException failure) {
        var response = envelope.failure(failure.code());
        return ResponseEntity.status(response.status()).body(response.body());
    }
}
