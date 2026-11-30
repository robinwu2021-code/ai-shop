package ai.neargo.shop.merchant.dictionary.mapper;

import ai.neargo.shop.merchant.dictionary.entity.SysAuthCode;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;

/**
 * 类目授权码的 Mapper。
 *
 * <p>这张表不是商户的数据，是全平台的字典；新的库表设计把它并入基础能力库的统一字典。
 * 经营类型与子行业已读写统一字典，见 {@code platform.port.BusinessTypeDictionarySource}。
 * 所以从商户域的 Mapper 集合里拆出来，放在自己的包里：商户域的代码不直接用这里的 Mapper，
 * 只通过 {@link ai.neargo.shop.merchant.dictionary.DictionaryCatalog} 读（守卫：MerchantSubdomainBoundaryTest）。
 */
public final class DictionaryMappers {

    private DictionaryMappers() {
    }

    /** 类目授权码目录。 */
    public interface SysAuthCodeMapper extends BaseMapper<SysAuthCode> {
    }
}
