package ai.neargo.shop.user.port;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.spi.user.UserQueryPort;
import ai.neargo.shop.user.entity.UsrAccount;
import ai.neargo.shop.user.mapper.UserMappers.UserMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * {@link UserQueryPort} 实现：别的域拿用户的展示信息。
 *
 * <p>从 {@code UserServiceImpl} 里抽出来的 —— Service 兼任 Port 时，
 * 两拨受众（本域 Controller / 别的域）共用一个类，改本域逻辑会不知不觉改掉跨域契约的行为。
 *
 * <p><b>只给手机号后四位</b>：别的域要么是展示（订单里显示买家）、要么是核对身份，
 * 两者都不需要完整号码。Port 的原则是「给调用方需要的最小事实」，
 * 手机号是最不该顺手多给的那一类。
 */
@Component
public class UserQueryPortImpl implements UserQueryPort {

    private static final int TAIL = 4;

    private final UserMapper userMapper;
    private final ai.neargo.shop.user.mapper.UserMappers.AddressMapper addressMapper;

    public UserQueryPortImpl(UserMapper userMapper,
                             ai.neargo.shop.user.mapper.UserMappers.AddressMapper addressMapper) {
        this.userMapper = userMapper;
        this.addressMapper = addressMapper;
    }

    /**
     * 取收货地址用于**下单时快照**。这是本类「只给后四位」那条规则的唯一例外，
     * 理由见 {@link UserQueryPort#receiverOf}：快照存的是这张单的事实，不是这个人的资料。
     */
    @Override
    public Optional<Receiver> receiverOf(String userNo, String addressId) {
        if (userNo == null || userNo.isBlank() || addressId == null || addressId.isBlank()) {
            return Optional.empty();
        }
        /*
         * **要带 userNo 条件**：地址表按 SELF 收窄，而下单是买家自己的会话，
         * 本来就查得到自己的地址。加这个条件是第二道 —— 万一将来这个 Port
         * 被一个不带用户上下文的路径调用（比如运营补单），它不该能拿到别人的地址。
         */
        ai.neargo.shop.user.entity.UsrAddress a = addressMapper.selectOne(
                Wrappers.<ai.neargo.shop.user.entity.UsrAddress>lambdaQuery()
                        .eq(ai.neargo.shop.user.entity.UsrAddress::getAddressId, addressId)
                        .eq(ai.neargo.shop.user.entity.UsrAddress::getUserNo, userNo)
                        .last("limit 1"));
        if (a == null) {
            return Optional.empty();
        }
        /*
         * **门牌要拼进去。** V319 把它从 detail 里分出来单独一列之后，
         * 这里不补一句的话，订单快照里的地址就只到楼盘为止 ——
         * 骑手拿到的是「阳光里小区」，最后 50 米没了，而地址簿页面上一切正常。
         * 加列只改写入、不改读出，正是这类改动最容易漏的一半。
         */
        String full = nz(a.getProvince()) + nz(a.getCity()) + nz(a.getDistrict())
                + nz(a.getDetail()) + houseSuffix(a.getHouseNo());
        return Optional.of(new Receiver(a.getName(), a.getPhone(), full, a.getLatE6(), a.getLngE6(), a.getSalutation()));
    }

    @Override
    public AddressCoordHealth addressCoordHealth() {
        // 走数据域，不绕（理由同 MerchantPortImpl.storeCoordHealth）
        var rows = addressMapper.selectList(Wrappers.<ai.neargo.shop.user.entity.UsrAddress>lambdaQuery());
        int withCoords = (int) rows.stream()
                .filter(a -> a.getLatE6() != null && a.getLngE6() != null).count();
        return new AddressCoordHealth(rows.size(), withCoords);
    }

    @Override
    public int addressesWithin(int latE6, int lngE6, int radiusM) {
        // 走数据域，不绕（同 addressCoordHealth）
        return (int) addressMapper.selectList(Wrappers.<ai.neargo.shop.user.entity.UsrAddress>lambdaQuery()
                        .isNotNull(ai.neargo.shop.user.entity.UsrAddress::getLatE6))
                .stream()
                .filter(a -> a.getLatE6() != null && a.getLngE6() != null)
                // ★ 与围栏判定同一个 Geo.meters，且**实参顺序也要一致**（cos 用的是第二个点的纬度）：
                //   围栏判的是 distance(社区, 地址)，这里也必须是 (社区, 地址)
                .filter(a -> ai.neargo.shop.common.Geo.meters(latE6, lngE6, a.getLatE6(), a.getLngE6()) <= radiusM)
                .count();
    }

    @Override
    public java.util.List<Point> addressPoints() {
        // 走数据域，不绕（同 addressCoordHealth）
        return addressMapper.selectList(Wrappers.<ai.neargo.shop.user.entity.UsrAddress>lambdaQuery()
                        .isNotNull(ai.neargo.shop.user.entity.UsrAddress::getLatE6))
                .stream()
                .filter(a -> a.getLatE6() != null && a.getLngE6() != null)
                .map(a -> new Point(a.getLatE6(), a.getLngE6()))
                .toList();
    }

    @Override
    public java.util.Optional<Point> buyerPoint(String userNo, String addressId) {
        String id = addressId;
        if (id == null || id.isBlank()) {
            var user = userMapper.selectOne(Wrappers.<UsrAccount>lambdaQuery()
                    .eq(UsrAccount::getUserNo, userNo).last("limit 1"));
            id = user == null ? null : user.getActiveAddressId();
        }
        if (id == null || id.isBlank()) {
            // 第三级：默认地址。新用户存完第一条就去下单，那条是默认、但不是「生效」
            var fallback = addressMapper.selectOne(
                    Wrappers.<ai.neargo.shop.user.entity.UsrAddress>lambdaQuery()
                            .eq(ai.neargo.shop.user.entity.UsrAddress::getUserNo, userNo)
                            .eq(ai.neargo.shop.user.entity.UsrAddress::getIsDefault, true)
                            .isNotNull(ai.neargo.shop.user.entity.UsrAddress::getLatE6)
                            .last("limit 1"));
            id = fallback == null ? null : fallback.getAddressId();
        }
        if (id == null || id.isBlank()) {
            return java.util.Optional.empty();
        }
        return receiverOf(userNo, id)
                .filter(r -> r.latE6() != null && r.lngE6() != null)
                .map(r -> new Point(r.latE6(), r.lngE6()));
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    /** 门牌前加一个空格好读；空的时候**什么都不加**，别留一个孤零零的尾巴 */
    private static String houseSuffix(String houseNo) {
        return houseNo == null || houseNo.isBlank() ? "" : " " + houseNo.trim();
    }

    @Override
    public Optional<UserBrief> find(String userNo) {
        if (userNo == null || userNo.isBlank()) {
            return Optional.empty();
        }
        UsrAccount u = userMapper.selectOne(Wrappers.<UsrAccount>lambdaQuery()
                .eq(UsrAccount::getUserNo, userNo).last("limit 1"));
        if (u == null) {
            return Optional.empty();
        }
        return Optional.of(brief(u));
    }

    /** 绕数据域：调用方是商家会话，账号表按本人收窄 */
    @Override
    public java.util.Map<String, UserBrief> findAll(java.util.Set<String> userNos) {
        if (userNos.isEmpty()) {
            return java.util.Map.of();
        }
        return DataScopeContext.executeWithoutScope(() -> userMapper.selectList(
                        Wrappers.<UsrAccount>lambdaQuery().in(UsrAccount::getUserNo, userNos))).stream()
                .collect(java.util.stream.Collectors.toMap(UsrAccount::getUserNo, UserQueryPortImpl::brief));
    }

    private static UserBrief brief(UsrAccount u) {
        return new UserBrief(u.getUserNo(), u.getNickname(), phoneTail(u.getPhone()), u.getAvatar());
    }

    private static String phoneTail(String phone) {
        return phone == null || phone.length() < TAIL ? ""
                : phone.substring(phone.length() - TAIL);
    }

    @Override
    public java.util.Optional<String> phoneOf(String userNo) {
        if (userNo == null || userNo.isBlank()) {
            return Optional.empty();
        }
        UsrAccount u = ai.neargo.common.data.scope.DataScopeContext.executeWithoutScope(() ->
                userMapper.selectOne(Wrappers.<UsrAccount>lambdaQuery()
                        .eq(UsrAccount::getUserNo, userNo).last("limit 1")));
        return Optional.ofNullable(u == null ? null : u.getPhone())
                .filter(p -> !p.isBlank());
    }

    @Override
    public java.util.Optional<String> communityOf(String userNo) {
        if (userNo == null || userNo.isBlank()) {
            return java.util.Optional.empty();
        }
        return java.util.Optional.ofNullable(
                        ai.neargo.common.data.scope.DataScopeContext.executeWithoutScope(() ->
                                userMapper.selectOne(com.baomidou.mybatisplus.core.toolkit.Wrappers
                                        .<ai.neargo.shop.user.entity.UsrAccount>lambdaQuery()
                                        .eq(ai.neargo.shop.user.entity.UsrAccount::getUserNo, userNo)
                                        .last("limit 1"))))
                .map(ai.neargo.shop.user.entity.UsrAccount::getCommunityNo)
                .filter(c -> c != null && !c.isBlank());
    }

    /** 绕数据域：限购是在买家会话里调，代客下单则是商家身份 —— 按域查会锁不到行，也就等于没锁 */
    @Override
    public boolean lockBuyer(String userNo) {
        if (userNo == null || userNo.isBlank()) {
            return false;
        }
        return DataScopeContext.executeWithoutScope(() -> userMapper.lockByUserNo(userNo)) != null;
    }
}
