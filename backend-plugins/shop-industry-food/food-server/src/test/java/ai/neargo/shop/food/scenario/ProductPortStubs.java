package ai.neargo.shop.food.scenario;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.product.industry.BundlePort;
import ai.neargo.shop.spi.product.industry.IndustryGoodsPort;
import ai.neargo.shop.spi.product.industry.ModifierPort;
import ai.neargo.shop.spi.product.industry.OptionSpecPort;
import ai.neargo.shop.spi.product.industry.StationRoutePort;
import ai.neargo.shop.spi.product.industry.StoreMenuPort;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 商品端口的内存替身。独立餐饮服务的类路径上不能有零售实现，这里只验它的装配与接口；
 * 端口落到商品表的真实读写由 food-core 的用例验证。套餐、加料的替身带锁且随事务退回，其余不退回。
 */
@Configuration(proxyBeanMethods = false)
class ProductPortStubs {
    @Bean Goods industryGoodsPort() { return new Goods(); }

    @Bean Options optionSpecPort() { return new Options(); }

    @Bean Routes stationRoutePort() { return new Routes(); }

    @Bean Menus storeMenuPort() { return new Menus(); }

    @Bean Bundles bundlePort() { return new Bundles(); }

    @Bean Modifiers modifierPort() { return new Modifiers(); }

    /** 与真实端口一致：写方法必须在调用方已开的事务里。 */
    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Product port write requires a caller transaction");
        }
    }

    private static <T> List<T> slice(List<T> rows, int page, int size) {
        return rows.stream().skip((page - 1L) * size).limit(size).toList();
    }

    /** 写入与带锁的读占住整个替身到事务结束；事务没提交就还原，与真实行锁和退回的效果一致。 */
    private abstract static class Locked {
        private final ReentrantLock lock = new ReentrantLock();

        abstract Runnable snapshot();

        final void enter() {
            requireTransaction();
            if (lock.isHeldByCurrentThread()) return;
            lock.lock();
            var restore = snapshot();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCompletion(int status) {
                    if (status != STATUS_COMMITTED) restore.run();
                    lock.unlock();
                }
            });
        }
    }

    private static <K, V> Runnable restoring(Map<K, V> rows) {
        var before = Map.copyOf(rows);
        return () -> {
            rows.clear();
            rows.putAll(before);
        };
    }

    static final class Bundles extends Locked implements BundlePort {
        private final Map<String, Head> heads = new ConcurrentSkipListMap<>();
        private final Map<String, Definition> definitions = new ConcurrentSkipListMap<>();

        void seed(Head head) { heads.put(key(head.entityNo(), head.skuNo()), head); }

        private static String key(String entity, String sku) { return entity + "/" + sku; }

        @Override Runnable snapshot() {
            var first = restoring(heads);
            var second = restoring(definitions);
            return () -> {
                first.run();
                second.run();
            };
        }

        @Override public Head head(String entity, String sku, boolean lock) {
            if (lock) enter();
            return heads.get(key(entity, sku));
        }

        @Override public List<Head> heads(String entity, Collection<String> skus, boolean lock) {
            if (lock) enter();
            return heads.values().stream().filter(h -> h.entityNo().equals(entity) && skus.contains(h.skuNo())).toList();
        }

        @Override public HeadPage page(String entity, int page, int size) {
            var rows = heads.values().stream().filter(h -> h.entityNo().equals(entity)).toList();
            return new HeadPage(slice(rows, page, size), rows.size());
        }

        @Override public void insertHead(Head head) {
            enter();
            if (heads.values().stream().anyMatch(h -> h.skuNo().equals(head.skuNo()))) {
                throw new DuplicateKeyException(head.skuNo());
            }
            seed(head);
        }

        @Override public boolean updateHead(Head head) {
            var stored = head(head.entityNo(), head.skuNo(), true);
            if (stored == null || stored.version() != head.version()) return false;
            seed(new Head(head.entityNo(), head.skuNo(), head.configVersion(), head.status(),
                    head.publishedRevisionNo(), head.version() + 1));
            return true;
        }

        @Override public Definition definition(String entity, String sku) {
            return definitions.getOrDefault(key(entity, sku), new Definition(List.of(), List.of()));
        }

        @Override public void replaceDefinition(String entity, String sku, Definition definition) {
            enter();
            definitions.put(key(entity, sku), definition);
        }

        @Override public boolean usedAsMember(String entity, String sku) {
            enter();
            return definitions.entrySet().stream().filter(e -> e.getKey().startsWith(entity + "/"))
                    .map(Map.Entry::getValue)
                    .anyMatch(d -> d.choices().stream().anyMatch(c -> sku.equals(c.skuNo()))
                            || d.groups().stream().anyMatch(g -> sku.equals(g.baseSkuNo())));
        }
    }

    static final class Modifiers extends Locked implements ModifierPort {
        private final Map<String, Modifier> heads = new ConcurrentSkipListMap<>();
        private final Map<String, List<Member>> combos = new ConcurrentSkipListMap<>();

        private static String key(String entity, String number) { return entity + "/" + number; }

        @Override Runnable snapshot() {
            var first = restoring(heads);
            var second = restoring(combos);
            return () -> {
                first.run();
                second.run();
            };
        }

        @Override public Modifier modifier(String entity, String number, boolean lock) {
            if (lock) enter();
            return heads.get(key(entity, number));
        }

        @Override public ModifierPage page(String entity, int page, int size) {
            var rows = heads.values().stream().filter(m -> m.entityNo().equals(entity)).toList();
            return new ModifierPage(slice(rows, page, size), rows.size());
        }

        @Override public void insert(Modifier modifier) {
            enter();
            if (heads.putIfAbsent(key(modifier.entityNo(), modifier.modifierNo()), modifier) != null) {
                throw new DuplicateKeyException(modifier.modifierNo());
            }
        }

        @Override public boolean update(Modifier modifier) {
            var stored = modifier(modifier.entityNo(), modifier.modifierNo(), true);
            if (stored == null || stored.version() != modifier.version()) return false;
            heads.put(key(modifier.entityNo(), modifier.modifierNo()), new Modifier(modifier.entityNo(),
                    modifier.modifierNo(), modifier.name(), modifier.kind(), modifier.salesSkuNo(),
                    modifier.inventoryMode(), modifier.status(), modifier.publishedRevisionNo(),
                    modifier.version() + 1));
            return true;
        }

        @Override public List<Member> members(String entity, Collection<String> numbers) {
            return numbers.stream().flatMap(n -> combos.getOrDefault(key(entity, n), List.of()).stream())
                    .sorted(Comparator.comparing(Member::memberNo)).toList();
        }

        @Override public void replaceMembers(String entity, String combo, List<Member> members) {
            enter();
            combos.put(key(entity, combo), List.copyOf(members));
        }
    }

    static final class Goods implements IndustryGoodsPort {
        private final TreeSet<List<String>> goods = new TreeSet<>(Comparator.comparing(List::toString));
        private final Map<String, Profile> profiles = new TreeMap<>();

        void add(String entity, String number) { goods.add(List.of(entity, number)); }

        private static String key(String entity, String industry, String number) {
            return String.join("/", entity, industry, number);
        }

        private List<Profile> of(String entity, String industry) {
            return profiles.entrySet().stream().filter(e -> e.getKey().startsWith(key(entity, industry, "")))
                    .map(Map.Entry::getValue).toList();
        }

        @Override public Profile profile(String entity, String industry, String number, boolean lock) {
            return profiles.get(key(entity, industry, number));
        }

        @Override public List<Profile> profiles(String entity, String industry) { return of(entity, industry); }

        @Override public List<String> profiledGoodsNos(String entity, String industry, boolean includeDeleted) {
            return of(entity, industry).stream().map(Profile::goodsNo).toList();
        }

        @Override public boolean createProfile(String industry, Profile profile) {
            requireTransaction();
            return goods.contains(List.of(profile.entityNo(), profile.goodsNo()))
                    && profiles.putIfAbsent(key(profile.entityNo(), industry, profile.goodsNo()), profile) == null;
        }

        @Override public boolean updateProfile(String industry, Profile profile) {
            requireTransaction();
            String key = key(profile.entityNo(), industry, profile.goodsNo());
            var stored = profiles.get(key);
            if (stored == null || stored.version() != profile.version()) return false;
            profiles.put(key, new Profile(profile.entityNo(), profile.goodsNo(), profile.content(),
                    profile.version() + 1));
            return true;
        }
    }

    static final class Options implements OptionSpecPort {
        private record OwnedItem(String entity, Item item) { }

        private record OwnedLink(String entity, Link link) { }

        private final Map<String, Group> groups = new TreeMap<>();
        private final List<OwnedItem> items = new ArrayList<>();
        private final List<OwnedLink> links = new ArrayList<>();

        void seed(Group group, Item item) {
            groups.put(group.entityNo() + "/" + group.groupNo(), group);
            items.add(new OwnedItem(group.entityNo(), item));
        }

        void link(String entity, Link link) { links.add(new OwnedLink(entity, link)); }

        @Override public Group group(String entity, String number, boolean lock) {
            return groups.get(entity + "/" + number);
        }

        @Override public List<Group> groups(String entity, Collection<String> numbers) {
            return groups.values().stream()
                    .filter(g -> g.entityNo().equals(entity) && numbers.contains(g.groupNo())).toList();
        }

        @Override public GroupPage page(String entity, int page, int size) {
            var rows = groups.values().stream().filter(g -> g.entityNo().equals(entity)).toList();
            return new GroupPage(slice(rows, page, size), rows.size());
        }

        @Override public void insertGroup(Group group) {
            requireTransaction();
            if (groups.putIfAbsent(group.entityNo() + "/" + group.groupNo(), group) != null) {
                throw new DuplicateKeyException(group.groupNo());
            }
        }

        @Override public boolean updateGroup(Group group) {
            requireTransaction();
            var stored = group(group.entityNo(), group.groupNo(), true);
            if (stored == null || stored.version() != group.version()) return false;
            groups.put(group.entityNo() + "/" + group.groupNo(), new Group(group.entityNo(), group.groupNo(),
                    group.name(), group.minQty(), group.maxQty(), group.status(), group.selectionRules(),
                    group.publishedRevisionNo(), group.version() + 1));
            return true;
        }

        @Override public List<Item> items(String entity, Collection<String> numbers) {
            return items.stream().filter(i -> i.entity().equals(entity) && numbers.contains(i.item().groupNo()))
                    .map(OwnedItem::item).sorted(Comparator.comparingInt(Item::sortNo).thenComparing(Item::itemNo))
                    .toList();
        }

        @Override public Item item(String entity, String number, boolean lock) {
            return items.stream().filter(i -> i.entity().equals(entity) && i.item().itemNo().equals(number))
                    .map(OwnedItem::item).findFirst().orElse(null);
        }

        @Override public void replaceItems(String entity, String group, List<Item> replacement) {
            requireTransaction();
            for (var item : replacement) {
                var stored = item(entity, item.itemNo(), true);
                if (stored != null && !stored.groupNo().equals(group)) throw new DuplicateKeyException(item.itemNo());
            }
            items.removeIf(i -> i.entity().equals(entity) && i.item().groupNo().equals(group));
            replacement.forEach(item -> items.add(new OwnedItem(entity, new Item(group, item.itemNo(),
                    item.sourceKind(), item.sourceNo(), item.minQty(), item.maxQty(), item.defaultQty(),
                    item.sortNo()))));
        }

        @Override public List<Link> linksOfGoods(String entity, String goods, boolean lock) {
            return links.stream().filter(l -> l.entity().equals(entity) && l.link().goodsNo().equals(goods))
                    .map(OwnedLink::link).sorted(Comparator.comparingInt(Link::sortNo).thenComparing(Link::groupNo))
                    .toList();
        }

        @Override public List<Link> linksOfGroup(String entity, String group, boolean lock) {
            return links.stream().filter(l -> l.entity().equals(entity) && l.link().groupNo().equals(group))
                    .map(OwnedLink::link).sorted(Comparator.comparing(Link::goodsNo)).toList();
        }

        @Override public void addLink(String entity, Link link) {
            requireTransaction();
            if (linksOfGroup(entity, link.groupNo(), true).stream().anyMatch(l -> l.goodsNo().equals(link.goodsNo()))) {
                throw new DuplicateKeyException(link.goodsNo());
            }
            link(entity, link);
        }

        @Override public void removeLink(String entity, String group, String goods) {
            requireTransaction();
            links.removeIf(l -> l.entity().equals(entity) && l.link().groupNo().equals(group)
                    && l.link().goodsNo().equals(goods));
        }
    }

    static final class Routes implements StationRoutePort {
        private record Row(String entity, String store, String goods, Route route) { }

        private final List<Row> rows = new ArrayList<>();

        private List<Row> of(String entity, String store) {
            return rows.stream().filter(r -> r.entity().equals(entity) && r.store().equals(store)).toList();
        }

        @Override public List<Route> routesOfSku(String entity, String store, String sku, boolean lock) {
            return of(entity, store).stream().map(Row::route).filter(r -> r.skuNo().equals(sku)).toList();
        }

        @Override public List<Route> routesOfGoods(String entity, String store, Collection<String> goods) {
            return of(entity, store).stream().filter(r -> goods.contains(r.goods())).map(Row::route).toList();
        }

        @Override public List<Route> routesOfStation(String entity, String store, String station) {
            return of(entity, store).stream().map(Row::route).filter(r -> r.active() && r.stationNo().equals(station))
                    .sorted(Comparator.comparing(Route::skuNo).thenComparing(Route::taskRole)).toList();
        }

        @Override public void replace(String entity, String store, String goods, String sku, long version,
                Collection<Route> active) {
            requireTransaction();
            var retired = routesOfSku(entity, store, sku, true).stream().filter(old -> active.stream().noneMatch(
                    now -> now.stationNo().equals(old.stationNo()) && now.taskRole().equals(old.taskRole()))).toList();
            rows.removeIf(r -> r.entity().equals(entity) && r.store().equals(store) && r.route().skuNo().equals(sku));
            retired.forEach(r -> rows.add(new Row(entity, store, goods,
                    new Route(sku, r.stationNo(), r.taskRole(), version, false))));
            active.forEach(r -> rows.add(new Row(entity, store, goods,
                    new Route(sku, r.stationNo(), r.taskRole(), version, true))));
        }
    }

    static final class Menus implements StoreMenuPort {
        private final Map<String, Head> heads = new TreeMap<>();
        private final Map<String, List<Category>> categories = new TreeMap<>();
        private final Map<String, List<Rule>> rules = new TreeMap<>();
        private final List<Release> releases = new ArrayList<>();

        List<Release> releases() { return List.copyOf(releases); }

        private static String key(String entity, String menu) { return entity + "/" + menu; }

        private List<Head> of(String entity, String store) {
            return heads.values().stream().filter(h -> h.entityNo().equals(entity) && h.storeNo().equals(store))
                    .toList();
        }

        private String existing(String entity, String menu) {
            if (!heads.containsKey(key(entity, menu))) throw BizException.of(ErrorCode.NOT_FOUND);
            return key(entity, menu);
        }

        @Override public Head menu(String entity, String store, String menu, boolean lock) {
            var head = heads.get(key(entity, menu));
            return head == null || !head.storeNo().equals(store) ? null : head;
        }

        @Override public HeadPage page(String entity, String store, String status, String keyword, int page,
                int size) {
            var rows = of(entity, store).stream().filter(h -> status == null || h.status().equals(status))
                    .filter(h -> keyword == null || h.name().contains(keyword)).toList();
            return new HeadPage(slice(rows, page, size), rows.size());
        }

        @Override public List<String> activeMenuNos(String entity, String store) {
            return of(entity, store).stream().filter(h -> !DISABLED.equals(h.status())).map(Head::menuNo).toList();
        }

        @Override public void insert(Head head) {
            requireTransaction();
            if (heads.putIfAbsent(key(head.entityNo(), head.menuNo()), head) != null) {
                throw new DuplicateKeyException(head.menuNo());
            }
        }

        @Override public boolean update(Head head, String actor) {
            requireTransaction();
            var stored = menu(head.entityNo(), head.storeNo(), head.menuNo(), true);
            if (stored == null || stored.version() != head.version()) return false;
            heads.put(key(head.entityNo(), head.menuNo()), new Head(head.entityNo(), head.storeNo(), head.menuNo(),
                    head.name(), head.menuType(), head.timezone(), head.validFrom(), head.validTo(), head.priority(),
                    head.exclusiveGroup(), head.status(), head.orderSources(), head.fulfillments(), head.extension(),
                    head.version() + 1));
            return true;
        }

        @Override public List<Category> categories(String entity, String menu) {
            return categories.getOrDefault(existing(entity, menu), List.of());
        }

        @Override public void replaceCategories(String entity, String store, String menu, List<Category> rows) {
            requireTransaction();
            categories.put(existing(entity, menu), rows.stream()
                    .sorted(Comparator.comparing(Category::sortNo).thenComparing(Category::categoryNo))
                    .map(c -> new Category(c.categoryNo(), c.name(), c.sortNo(), c.items().stream()
                            .sorted(Comparator.comparing(Item::sortNo).thenComparing(Item::itemNo)).toList()))
                    .toList());
        }

        @Override public List<Rule> rules(String entity, String menu) {
            return rules.getOrDefault(existing(entity, menu), List.of());
        }

        @Override public void replaceRules(String entity, String menu, List<Rule> replacement) {
            requireTransaction();
            rules.put(existing(entity, menu), List.copyOf(replacement));
        }

        @Override public void release(Head head, Release release) {
            requireTransaction();
            releases.add(release);
        }
    }
}
