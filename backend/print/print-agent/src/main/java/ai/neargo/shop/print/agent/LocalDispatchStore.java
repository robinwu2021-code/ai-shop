package ai.neargo.shop.print.agent;

import ai.neargo.shop.print.agent.AgentModels.*;
import ai.neargo.shop.print.api.dto.PrintProtocolDtos.*;

import java.time.*;
import java.util.*;

/** 代理本地投递库，以 {@code attemptNo} 为键。 */
public interface LocalDispatchStore {
    boolean cancelBeforeSubmittingAndAppendEvent(
            String attemptNo, long expectedRevision, LocalEvent event);

    long nextSequence(String attemptNo);

    void receiveAndCommit(ClaimedAttempt attempt);

    Optional<LocalDispatch> find(String attemptNo);

    void applyLease(String attemptNo, long expectedRevision, Instant leaseUntil);

    void markSubmittingAndAppendEvent(String attemptNo, long expectedRevision, LocalEvent event);

    void recordObservationAndAppendEvent(
            String attemptNo, QueueObservation observation, LocalEvent event);

    /** 不经本地投递行直接记一条事件（服务端要取消、本地从没收到过的投递）。 */
    void appendEvent(LocalEvent event);

    List<LocalDispatch> unresolved(int limit);

    List<LocalEvent> pendingEvents(int limit);

    void markEventsAcknowledged(Set<String> eventNos);
}
