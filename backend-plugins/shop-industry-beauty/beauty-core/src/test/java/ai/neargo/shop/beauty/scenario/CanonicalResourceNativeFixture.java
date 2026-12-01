package ai.neargo.shop.beauty.scenario;

import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.resource.ResourceBookingPort;
import ai.neargo.shop.spi.resource.ResourceBookingPort.Receipt;
import ai.neargo.shop.spi.resource.ResourceCandidatesPort;
import ai.neargo.shop.spi.resource.ResourceFactsPort;
import ai.neargo.shop.spi.resource.ResourceSourceAuthorityPort;
import ai.neargo.shop.spi.schedule.ScheduleWindowsPort;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/** Loads the real embedded host beside the independently compilable beauty package. */
final class CanonicalResourceNativeFixture implements AutoCloseable {
    private final URLClassLoader host;
    private final AtomicBoolean dropQuery = new AtomicBoolean();
    private ResourceBookingPort delegate;
    private ResourceCandidatesPort candidates;
    private String droppedAction = "CONFIRM";

    void dropResponseFor(String action) {
        droppedAction = action;
    }

    CanonicalResourceNativeFixture(Path hostClasses) throws IOException {
        host = new URLClassLoader(new URL[] {hostClasses.toUri().toURL()}, getClass().getClassLoader());
    }

    ResourceBookingPort port() {
        return (ResourceBookingPort) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {ResourceBookingPort.class}, (proxy, method, args) -> {
                    try {
                        var receipt = args != null && args.length > 1 && args[1] instanceof Receipt value
                                ? value : null;
                        boolean dropping = receipt != null && droppedAction.equals(receipt.binding().action());
                        if (dropping && "queryOriginal".equals(method.getName())
                                && dropQuery.compareAndSet(true, false)) {
                            return Optional.empty();
                        }
                        var result = method.invoke(delegate, args);
                        if (dropping && "executeOriginal".equals(method.getName())) {
                            dropQuery.set(true);
                            throw new IllegalStateException("test drops the committed resource response");
                        }
                        return result;
                    } catch (InvocationTargetException exception) {
                        throw exception.getCause();
                    }
                });
    }

    List<ResourceCandidatesPort.Capacity> capacity(ResourceCandidatesPort.CapacityQuery query) {
        return candidates.capacity(query);
    }

    void connect(ApplicationContext context, String schema) throws ReflectiveOperationException {
        var source = context.getBean(DataSource.class);
        var tx = context.getBean("transactionManager", PlatformTransactionManager.class);
        var json = context.getBean(ObjectMapper.class);
        var journal = context.getBean(RequestIdempotencyPort.class);
        var completion = construct("booking.impl.RsvCommandCompletion", source, tx, journal);
        var hold = construct("booking.impl.RsvHoldLookup", source, completion, json, schema);
        var acceptance = construct("booking.impl.RsvCommandAcceptance", tx, journal);
        var clocks = new StaticListableBeanFactory().getBeanProvider(Clock.class);
        ScheduleWindowsPort schedules = q -> q.resourceNos().stream().map(resource ->
                new ScheduleWindowsPort.Window(resource, q.storeNo(), "ACTIVE_APPOINTMENT_STAFF",
                        q.startAt(), q.endAt(), List.of("WEEKLY"))).toList();
        var release = construct("booking.impl.RsvHoldRelease", source, completion, hold, json, clocks, schema);
        var create = construct("booking.impl.RsvCreateOrConfirm", source, completion, hold, release, schedules,
                json, clocks, schema);
        var authority = context.getBean(ResourceSourceAuthorityPort.class);
        var authorizations = Proxy.newProxyInstance(host,
                new Class<?>[] {type("service.ResourceSourceAuthorizationService")}, (proxy, method, args) -> {
                    if (!"authorizeOriginal".equals(method.getName())) {
                        throw new AssertionError(method.getName());
                    }
                    var actor = SecurityUtils.requireUser();
                    return authority.freeze(new ResourceSourceAuthorityPort.Request(
                            (ResourceSourceAuthorityPort.Binding) args[0], actor.userNo(), actor.realm().name(),
                            actor.subjectKind().name()));
                });
        var stores = Proxy.newProxyInstance(host,
                new Class<?>[] {type("mapper.MerchantMappers$MchStoreMapper")}, (proxy, method, args) -> {
                    if (!"selectActiveScope".equals(method.getName())) {
                        throw new AssertionError(method.getName());
                    }
                    return construct("dto.ResourceCommandScopeRow", args[0], args[1], args[2]);
                });
        delegate = (ResourceBookingPort) construct("booking.port.ResourceBookingPortImpl", null, null, null,
                null, null, null, provider(completion), provider(hold), provider(release), authorizations,
                provider(acceptance), provider(create), stores);
        var reader = type("booking.port.RsvResourceCapacityRead")
                .getDeclaredConstructor(DataSource.class, PlatformTransactionManager.class);
        reader.setAccessible(true);
        var capacity = reader.newInstance(source, tx);
        ResourceFactsPort facts = q -> q.resourceNos().stream().map(no -> new ResourceFactsPort.ResourceFact(
                no, ResourceFactsPort.Type.STAFF, null, "P" + no.substring(1), "Technical QA", 1, false)).toList();
        candidates = (ResourceCandidatesPort) construct("booking.port.ResourceCandidatesPortImpl", null, null,
                null, null, facts, null, null, delegate, stores, provider(capacity));
    }

    private Object provider(Object value) {
        var factory = new StaticListableBeanFactory();
        factory.addBean("value", value);
        return factory.getBeanProvider(value.getClass());
    }

    private Class<?> type(String name) throws ReflectiveOperationException {
        return Class.forName("ai.neargo.shop.merchant." + name, true, host);
    }

    private Object construct(String name, Object... args) throws ReflectiveOperationException {
        return type(name).getConstructors()[0].newInstance(args);
    }

    @Override
    public void close() throws IOException {
        host.close();
    }
}
