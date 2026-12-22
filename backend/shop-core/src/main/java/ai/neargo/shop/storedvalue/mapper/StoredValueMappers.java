package ai.neargo.shop.storedvalue.mapper;

import ai.neargo.shop.common.config.MemberMarketingTableMapper;
import ai.neargo.shop.storedvalue.entity.SvAccount;
import ai.neargo.shop.storedvalue.entity.SvEntry;
import ai.neargo.shop.storedvalue.entity.SvHoldAllocation;
import ai.neargo.shop.storedvalue.entity.SvLot;
import ai.neargo.shop.storedvalue.entity.SvPlan;
import ai.neargo.shop.storedvalue.entity.SvRecharge;
import ai.neargo.shop.storedvalue.entity.SvUsage;
import ai.neargo.shop.storedvalue.entity.SvUseIntent;
import ai.neargo.shop.storedvalue.entity.SvVoucher;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/** 储值的表，都在会员营销库。 */
public final class StoredValueMappers {

    private StoredValueMappers() {
    }

    public interface PlanMapper extends MemberMarketingTableMapper<SvPlan> {
    }

    public interface AccountMapper extends MemberMarketingTableMapper<SvAccount> {

        /** 改余额并占用下一个凭证序号；改完余额小于冻结就不改，返回 0 */
        @Update("UPDATE sv_account SET principal_amount=principal_amount+#{principal}, bonus_amount=bonus_amount+#{bonus},"
                + " account_seq=account_seq+1, version=version+1 WHERE id=#{id}"
                + " AND principal_amount+#{principal}>=held_principal_amount AND bonus_amount+#{bonus}>=held_bonus_amount")
        int move(@Param("id") long id, @Param("principal") long principal, @Param("bonus") long bonus);

        /** 冻结（负数是解冻）；冻结额不能小于 0，也不能大于余额 */
        @Update("UPDATE sv_account SET held_principal_amount=held_principal_amount+#{principal},"
                + " held_bonus_amount=held_bonus_amount+#{bonus}, version=version+1 WHERE id=#{id}"
                + " AND held_principal_amount+#{principal} BETWEEN 0 AND principal_amount"
                + " AND held_bonus_amount+#{bonus} BETWEEN 0 AND bonus_amount")
        int hold(@Param("id") long id, @Param("principal") long principal, @Param("bonus") long bonus);
    }

    public interface LotMapper extends MemberMarketingTableMapper<SvLot> {

        @Update("UPDATE sv_lot SET principal_amount=principal_amount+#{principal}, bonus_amount=bonus_amount+#{bonus},"
                + " version=version+1 WHERE id=#{id}"
                + " AND principal_amount+#{principal} BETWEEN held_principal_amount AND origin_principal_amount"
                + " AND bonus_amount+#{bonus} BETWEEN held_bonus_amount AND origin_bonus_amount")
        int move(@Param("id") long id, @Param("principal") long principal, @Param("bonus") long bonus);

        @Update("UPDATE sv_lot SET held_principal_amount=held_principal_amount+#{principal},"
                + " held_bonus_amount=held_bonus_amount+#{bonus}, version=version+1 WHERE id=#{id}"
                + " AND held_principal_amount+#{principal} BETWEEN 0 AND principal_amount"
                + " AND held_bonus_amount+#{bonus} BETWEEN 0 AND bonus_amount")
        int hold(@Param("id") long id, @Param("principal") long principal, @Param("bonus") long bonus);
    }

    public interface RechargeMapper extends MemberMarketingTableMapper<SvRecharge> {
    }

    public interface VoucherMapper extends MemberMarketingTableMapper<SvVoucher> {
    }

    public interface EntryMapper extends MemberMarketingTableMapper<SvEntry> {
    }

    public interface HoldAllocationMapper extends MemberMarketingTableMapper<SvHoldAllocation> {
    }

    public interface UseIntentMapper extends MemberMarketingTableMapper<SvUseIntent> {
    }

    public interface UsageMapper extends MemberMarketingTableMapper<SvUsage> {
    }
}
