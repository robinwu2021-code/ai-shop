package ai.neargo.shop.merchant.dictionary;

import ai.neargo.shop.merchant.dictionary.entity.SysAuthCode;
import java.util.List;

/**
 * 商户域读类目授权码的唯一入口（经营类型与子行业走 {@code DictionaryPort}）。
 *
 * <p>字典在新设计里属于基础能力库，和商户不在一个库。商户域只读它、不和它同事务，
 * 所以这里只有查询；维护它的是 {@code dictionary.impl} 里的管理服务。
 */
public interface DictionaryCatalog {

    /** 启用中的类目授权码，按排序。 */
    List<SysAuthCode> enabledAuthCodes();
}
