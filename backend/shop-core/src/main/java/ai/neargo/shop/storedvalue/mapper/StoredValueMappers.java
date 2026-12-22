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

/** 储值的表，都在会员营销库。 */
public final class StoredValueMappers {

    private StoredValueMappers() {
    }

    public interface PlanMapper extends MemberMarketingTableMapper<SvPlan> {
    }

    public interface AccountMapper extends MemberMarketingTableMapper<SvAccount> {
    }

    public interface LotMapper extends MemberMarketingTableMapper<SvLot> {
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
