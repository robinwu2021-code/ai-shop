package ai.neargo.shop.merchant.service;

/**
 * 换负责人：主体老板与集团所有人两层同步的<b>唯一入口</b>（TDD-B端角色授权单一真源 AC5，O-D5-10）。
 *
 * <p>老板分两层，各存一处：主体老板 {@code mch_account.is_owner}，集团所有人 {@code mch_group.owner_actor_no}。
 * 换人时两处若分开改，就会出现「主体换了老板、集团仍认旧人」—— 旧老板照样能在集团层看全部门店。
 *
 * <p>本接口只落规则；「双方确认」与运营替主体换负责人的端点随 O-D5-10 另做，调用方确认完成后再调这里。
 */
public interface OwnershipTransferService {

    /**
     * 把主体的老板换成本主体的另一个在职账号。
     *
     * <ul>
     *   <li>旧老板行 {@code is_owner=0}、新老板行 {@code is_owner=1}，同一事务</li>
     *   <li>主体所在集团的所有人若就是旧老板，改为新老板；集团 {@code auth_revision+1}</li>
     *   <li>旧老板以 {@code OWNER_ACCOUNT} 为来源授出的权限码授权随之失效（实时复核认的是「来源仍是老板」），
     *       需新老板重新授出；门店角色授权不受影响</li>
     * </ul>
     *
     * @param operator 操作人（带前缀），记在改动行上
     */
    void transfer(String entityNo, String newOwnerAccountNo, String operator);
}
