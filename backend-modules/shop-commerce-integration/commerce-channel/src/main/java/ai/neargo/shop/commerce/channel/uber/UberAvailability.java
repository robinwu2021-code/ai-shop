package ai.neargo.shop.commerce.channel.uber;

import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.spi.commerce.ChannelAvailabilityGateway.Publication;
import ai.neargo.shop.spi.commerce.ChannelAvailabilityGateway.Result;
import ai.neargo.shop.spi.commerce.ChannelAvailabilityGateway.Status;
import ai.neargo.shop.spi.commerce.ChannelAvailabilitySourcePort.Kind;
import ai.neargo.shop.spi.commerce.ChannelAvailabilitySourcePort.State;
import ai.neargo.shop.spi.commerce.ChannelAvailabilitySourcePort.StoreMode;
import ai.neargo.shop.spi.commerce.ChannelSourceValidationPort.Owner;

import java.time.Instant;
import java.util.LinkedHashMap;

/** 渠道只控制接单暂停；营业时间外、平台暂停和商家主动暂停不可互相替代。 */
record UberAvailability(String profile, UberApi api) {
    Result publish(Publication command) {
        String path = endpoint(command);
        boolean open = command.source().state() == State.OPEN;
        var body = new LinkedHashMap<String, String>();
        body.put("status", open ? "ONLINE" : "PAUSED");
        Instant next = command.source().nextChangeAt();
        if (next != null && !next.isAfter(Instant.now())) return result(command, Status.REJECTED, "EXPIRED");
        if (!open) {
            body.put("reason", "Paused by merchant");
            if (next != null) body.put("paused_until", next.toString());
        }
        try {
            int code = api.request("POST", path, "eats.store.status.write", body).status();
            if (code == 204) return result(command, Status.CONFIRMED, "HTTP204");
            if (code == 400 || code == 403 || code == 404) return result(command, Status.REJECTED, "HTTP" + code);
        } catch (RuntimeException unavailable) {
            // 远端可能已经执行，交给只读恢复。
        }
        return result(command, Status.UNKNOWN, null);
    }

    Result query(Publication command) {
        String path = endpoint(command);
        try {
            var response = api.request("GET", path, "eats.store", null);
            if (response.status() == 200) {
                String status = response.body().path("status").stringValue(null);
                String reason = response.body().path("offlineReason").stringValue(null);
                boolean matches = command.source().state() == State.OPEN
                        ? "ONLINE".equals(status)
                        : "OFFLINE".equals(status) && "PAUSED_BY_RESTAURANT".equals(reason)
                                && command.source().nextChangeAt() == null;
                if (matches) return result(command, Status.CONFIRMED, "GET_" + status);
            }
        } catch (RuntimeException unavailable) {
            // 查询不到原事实时不能推定状态或补发 POST。
        }
        return result(command, Status.UNKNOWN, null);
    }

    private String endpoint(Publication command) {
        var scope = command.scope();
        var source = command.source().query();
        String store = UberApi.requireUuid(scope.externalStoreRef());
        if (!profile.equals(scope.profileNo()) || !store.equals(scope.externalAccountRef())
                || !store.equals(command.identity().externalRef()) || !scope.entityNo().equals(source.entityNo())
                || !scope.storeNo().equals(source.storeNo()) || !scope.storeNo().equals(source.resourceRef())
                || source.owner() != Owner.FOOD || source.kind() != Kind.STORE
                || source.storeMode() != StoreMode.ACCEPTING_ORDERS
                || command.source().state() != State.OPEN && command.source().state() != State.CLOSED
                        && command.source().state() != State.SUSPENDED) {
            throw new IllegalArgumentException("Invalid Uber availability scope");
        }
        return "/v1/eats/store/" + store + "/status";
    }

    private Result result(Publication command, Status status, String receipt) {
        return new Result(command.operationNo(), PricingSnapshotHash.of(command), status,
                receipt == null ? null : "UBER:" + command.operationNo() + ":" + receipt);
    }
}
