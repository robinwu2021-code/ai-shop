"""Shared module bindings from ModuleMapperScanConfig and the v2 deployment."""

HANDLE_DB = {'main': 'n_base', 'platform': 'n_base', 'common': 'n_base', 'job': 'n_base', 'trade': 'n_trade_full',
             'product': 'n_trade_full', 'industry': 'n_industry', 'memberMarketing': 'n_member', 'invoice': 'n_service',
             'notification': 'n_service', 'print': 'n_service', 'risk': 'n_service',
             'media': 'n_service', 'logistics': 'n_service', 'secret': 'n_secret'}
MARKERS = {'PlatformTableMapper': 'platform', 'PlatformSqlMapper': 'platform', 'TradeTableMapper': 'trade',
           'TradeSqlMapper': 'trade', 'ProductTableMapper': 'product', 'IndustryTableMapper': 'industry',
           'MemberMarketingTableMapper': 'memberMarketing', 'MemberMarketingSqlMapper': 'memberMarketing',
           'CommonTableMapper': 'common', 'RiskTableMapper': 'risk', 'JobTableMapper': 'job',
           'MediaTableMapper': 'media'}


def handle(pkg, names):
    for prefix, h in (('ai.neargo.secret', 'secret'), ('ai.neargo.shop.invoice.mapper', 'invoice'),
                      ('ai.neargo.shop.printing', 'print'), ('ai.neargo.shop.print.core', 'print'),
                      ('ai.neargo.shop.logistics.mapper', 'logistics'),
                      ('ai.neargo.shop.message.mapper', 'notification'), ('ai.neargo.shop.realtime.core.mapper', 'notification')):
        if pkg.startswith(prefix):
            return h
    return next((h for m, h in MARKERS.items() if m in names), 'trade' if pkg.startswith('ai.neargo.shop.retail.commerce') else 'main')
