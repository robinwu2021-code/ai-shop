#!/usr/bin/env python3
"""打印模块（平台服务库 n_service 的 prn_* 表）的实体与 Mapper 生成器（Pocket《05-打印模块需求与设计》M2）。

真源：docs/technical/design/schema/ddl/12-n_service.sql 里的 prn_* 表（10 张）与共用导出表 file_export。
产物：backend/print/print-core/src/main/java/ai/neargo/shop/print/core/persistence/
    entity/<表驼峰>.java     一表一个实体；审计八列齐全的继承 BaseEntity，其余按设计实有列逐列映射（设计对多数打印表省掉了 deleted）；
                             业务列带 updateStrategy = ALWAYS（先读后改，置空也要落库）
    mapper/PrnTableMappers.java 一表一个 Mapper，继承 BaseMapper，由打印句柄（PRINT_SQL_SESSION_FACTORY）按包扫描绑定

    python3 backend/scripts/gen-print-entities.py          # 生成
    python3 backend/scripts/gen-print-entities.py --check  # 只核对产物是否最新

不要手改产物：表结构变了先改设计 DDL 再重跑。类型映射、保留字与关键字处理沿用 gen-trade-entities.py。
导出文件 file_export 是各模块共用的表：实体生成到共用模块 shop-store-mybatis（ai.neargo.shop.file.export.FileExport），
各模块在自己的句柄上各绑一个 Mapper；打印的那个（FileExportMapper）一并写进 PrnTableMappers。
"""
import importlib.util
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
_spec = importlib.util.spec_from_file_location('gen_trade_entities', os.path.join(HERE, 'gen-trade-entities.py'))
trade = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(trade)

ROOT = trade.ROOT
DDL = os.path.join(ROOT, 'docs/technical/design/schema/ddl/12-n_service.sql')
PACKAGE = 'ai.neargo.shop.print.core.persistence'
OUT = os.path.join(ROOT, 'backend/print/print-core/src/main/java', *PACKAGE.split('.'))
AUDIT = trade.AUDIT
GENERATOR = 'backend/scripts/gen-print-entities.py'
# 共用表：表名 → (包, 输出目录, 库说明)
SHARED = {
    'file_export': ('ai.neargo.shop.file.export',
                    os.path.join(ROOT, 'backend/shop-store-mybatis/src/main/java/ai/neargo/shop/file/export'),
                    '平台服务库 n_service，各模块共用'),
}


def parse():
    trade.DDL = DDL
    return [t for t in trade.parse() if t[0].startswith('prn_') or t[0] in SHARED]


AUDIT_ANNOTATIONS = {
    'id': ['@TableId(type = IdType.AUTO)'],
    'created_at': ['@TableField(fill = FieldFill.INSERT)'],
    'created_by': ['@TableField(fill = FieldFill.INSERT)'],
    'updated_at': ['@TableField(fill = FieldFill.INSERT_UPDATE)'],
    'updated_by': ['@TableField(fill = FieldFill.INSERT_UPDATE)'],
    'version': ['@Version'],
    'deleted': ['@TableLogic'],
}
AUDIT_IMPORTS = {
    'id': ['IdType', 'TableId'], 'created_at': ['FieldFill', 'TableField'], 'created_by': ['FieldFill', 'TableField'],
    'updated_at': ['FieldFill', 'TableField'], 'updated_by': ['FieldFill', 'TableField'],
    'version': ['Version'], 'deleted': ['TableLogic'],
}


def field_lines(table, cols, skip, imports):
    fields = []
    for c in cols:
        if c['name'] in skip:
            continue
        jtype = next((t for pat, t, imp in trade.TYPE_MAP if re.match(pat, c['type'])), None)
        if jtype is None:
            raise SystemExit(f'{table}.{c["name"]}: 未知类型 {c["type"]}')
        imp = next((i for pat, t, i in trade.TYPE_MAP if re.match(pat, c['type'])), None)
        if imp:
            imports.add(imp)
        if c['name'] in ('id', 'version'):
            jtype = 'Long'
        fname = trade.camel(c['name'])
        if fname in trade.JAVA_KEYWORDS:
            fname += 'Value'
        anns = list(AUDIT_ANNOTATIONS.get(c['name'], []))
        for a in AUDIT_IMPORTS.get(c['name'], []):
            imports.add('com.baomidou.mybatisplus.annotation.' + a)
        need_name = c['name'] in trade.MYSQL_RESERVED or trade.camel(c['name']) != fname
        parts = []
        if need_name:
            name = '`%s`' % c['name'] if c['name'] in trade.MYSQL_RESERVED else c['name']
            parts.append('value = "%s"' % name)
        if c['name'] not in AUDIT_ANNOTATIONS and c['name'] != 'tenant_no':
            # 业务列一律 ALWAYS：服务先读整行再改，置空（如吊销时清凭据摘要）也要写进库；沿用旧实体的写法
            parts.append('updateStrategy = FieldStrategy.ALWAYS')
            imports.add('com.baomidou.mybatisplus.annotation.FieldStrategy')
        if parts:
            imports.add('com.baomidou.mybatisplus.annotation.TableField')
            anns.append('@TableField(%s)' % ', '.join(parts))
        fields.append((trade.java_doc(c['comment']), anns, jtype, fname))
    return fields


def entity_source(table, cols, comment, package=PACKAGE + '.entity', where='平台服务库 n_service'):
    """审计八列齐全的继承 BaseEntity；设计里省掉了 version / deleted 的表（打印多数表如此）按实有列逐列映射，
    审计列带上与 BaseEntity 相同的注解，不硬加库里没有的列。"""
    names = {c['name'] for c in cols}
    imports = {'com.baomidou.mybatisplus.annotation.TableName', 'lombok.Getter', 'lombok.Setter'}
    if all(a in names for a in AUDIT):
        imports.add('ai.neargo.shop.common.BaseEntity')
        extends = ' extends BaseEntity'
        skip = set(AUDIT)
    else:
        if 'id' not in names:
            raise SystemExit(f'{table} 没有 id 列')
        extends = ''
        skip = set()
    fields = field_lines(table, cols, skip, imports)
    cls = trade.camel(table, True)
    out = ['package %s;' % package, '']
    out += ['import %s;' % i for i in sorted(imports)]
    out += ['', '/**', ' * %s' % trade.java_doc(comment), ' *',
            ' * <p>表 {@code %s}（%s）。由 {@code %s} 从设计 DDL 生成，不要手改。' % (table, where, GENERATOR),
            ' */', '@Getter', '@Setter', '@TableName("%s")' % table, 'public class %s%s {' % (cls, extends)]
    for doc, anns, jtype, fname in fields:
        out += ['', '    /** %s */' % doc] + ['    ' + a for a in anns] + ['    private %s %s;' % (jtype, fname)]
    out += ['}', '']
    return cls, '\n'.join(out)


def mapper_source(members):
    out = ['package %s.mapper;' % PACKAGE, '', 'import com.baomidou.mybatisplus.core.mapper.BaseMapper;']
    out += ['import %s.%s;' % (SHARED[t][0] if t in SHARED else PACKAGE + '.entity', cls)
            for t, cls in sorted(members, key=lambda m: (SHARED[m[0]][0] if m[0] in SHARED else PACKAGE + '.entity') + '.' + m[1])]
    out += ['', '/**', ' * 打印模块的表（平台服务库 n_service）：一表一个 Mapper。类名避开旧包的 PrintMappers，迁移期两套并存不撞 Bean 名。', ' *',
            ' * <p>由打印句柄（{@code ModuleDataSources.PRINT_SQL_SESSION_FACTORY}）按包扫描绑定。',
            ' * 由 {@code %s} 从设计 DDL 生成，不要手改；条件更新另写在服务里的 Wrapper 或单独的 SQL Mapper。' % GENERATOR,
            ' */', 'public final class PrnTableMappers {', '', '    private PrnTableMappers() {', '    }']
    for table, cls in members:
        obj = trade.camel(table[len('prn_'):] if table.startswith('prn_') else table, True)
        doc = '{@code %s}' % table + ('（共用表，打印句柄上的这一个）' if table in SHARED else '')
        out += ['', '    /** %s */' % doc, '    public interface %sMapper extends BaseMapper<%s> {' % (obj, cls), '    }']
    out += ['}', '']
    return '\n'.join(out)


def build():
    files = {}
    members = []
    for table, cols, comment in parse():
        if table in SHARED:
            pkg, out_dir, where = SHARED[table]
            cls, src = entity_source(table, cols, comment, pkg, where)
            files[os.path.join(out_dir, '%s.java' % cls)] = src
        else:
            cls, src = entity_source(table, cols, comment)
            files['entity/%s.java' % cls] = src
        members.append((table, cls))
    files['mapper/PrnTableMappers.java'] = mapper_source(members)
    return files


def main():
    files = build()
    check = '--check' in sys.argv
    existing = set()
    for sub in ('entity', 'mapper'):
        d = os.path.join(OUT, sub)
        if os.path.isdir(d):
            existing |= {'%s/%s' % (sub, f) for f in os.listdir(d) if f.endswith('.java')}
    stale = []
    for rel, src in files.items():
        p = os.path.join(OUT, rel)
        old = open(p, encoding='utf-8').read() if os.path.exists(p) else None
        if old != src:
            stale.append(rel)
            if not check:
                os.makedirs(os.path.dirname(p), exist_ok=True)
                open(p, 'w', encoding='utf-8').write(src)
    extra = sorted(existing - {f for f in files if not os.path.isabs(f)})
    if check:
        if stale or extra:
            raise SystemExit('✗ 打印实体/Mapper 与设计 DDL 不一致：%s' % ', '.join(stale + ['多余 ' + e for e in extra]))
        print('✓ 打印实体/Mapper 与设计 DDL 一致（%d 个文件）' % len(files))
        return
    for e in extra:
        os.remove(os.path.join(OUT, e))
    print('生成 %d 个文件（实体 %d）%s' % (len(files), len(files) - 1, '；变化 %d' % len(stale) if stale else ''))


if __name__ == '__main__':
    main()
