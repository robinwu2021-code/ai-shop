import { readFileSync } from 'node:fs';
import { resolve, sep } from 'node:path';
import { AUDIT } from './ddl.mjs';
import { hasSqlTableBinding, mappedSqlColumns, withoutJavaComments } from './java-sql.mjs';

/** Validate evidence before a non-ORM adapter can satisfy table ownership coverage. */
export function persistenceOwners(root, registry, schema) {
  if (!registry || Array.isArray(registry) || typeof registry !== 'object') throw new Error('Malformed persistence registry');
  const owners = new Set();
  const sources = new Map();
  const source = (path) => {
    if (sources.has(path)) return sources.get(path);
    const absolute = typeof path === 'string' && resolve(root, path);
    if (!absolute || !absolute.startsWith(resolve(root) + sep)
        || !absolute.includes('/src/main/') || !absolute.endsWith('.java')) throw new Error('Invalid owner source');
    const raw = withoutJavaComments(readFileSync(absolute, 'utf8'));
    const code = raw.replace(/"""[\s\S]*?"""|"(?:\\.|[^"\\])*"/g, ' ');
    const value = { raw, code, compact: code.replace(/\s+/g, '') };
    sources.set(path, value);
    return value;
  };
  for (const [table, entry] of Object.entries(registry)) {
    if (!/^[a-z][a-z0-9_]+$/.test(table) || !entry || typeof entry !== 'object') throw new Error('Malformed table owner');
    const owner = source(entry.owner);
    const query = source(entry.querySource);
    const adapter = /JdbcTemplate|JdbcClient|@(?:org\.apache\.ibatis\.annotations\.)?Mapper\b/.test(owner.code);
    const mapper = /extends\s+BaseMapper</.test(owner.code) && /@(Select|Insert|Update|Delete)\b/.test(owner.code);
    if (!adapter && !(entry.direct && mapper)) throw new Error(`${table}: no JDBC/MyBatis SQL adapter`);
    if (entry.querySource !== entry.owner) {
      const type = entry.owner.split('/').pop().replace('.java', '');
      if (!query.code.includes(type)) throw new Error(`${table}: query is not wired to owner`);
    }
    if (entry.dynamic) {
      if (entry.direct || entry.rowShape === 'SQL_COLUMNS') throw new Error('Direct SQL cannot use dynamic binding');
      const composition = owner.raw.replace(/\s+/g, '');
      const { prefix, suffix } = entry.dynamic;
      if (!['sys', 'inv'].includes(prefix) || !['_outbox_stream', '_outbox_delivery', '_outbox_operation'].includes(suffix)
          || table !== prefix + suffix || !composition.includes(`("${prefix}")`)
          || !composition.includes(`source.prefix+"${suffix}"`)) throw new Error(`${table}: invalid source-bound table composition`);
    } else {
      const queryText = query.raw;
      if (entry.rowShape === 'SQL_COLUMNS' || entry.direct) {
        if (!hasSqlTableBinding(queryText, table)) throw new Error(table + ': no executable SQL binding');
      }
      if (entry.rowShape === 'SQL_COLUMNS') {
        const mapped = mappedSqlColumns(queryText, table);
        const columns = schema?.get(table)?.cols.filter(c => !AUDIT.has(c.name));
        if (!columns?.length || columns.some(c => !mapped.has(c.name))) throw new Error(table + ': incomplete SQL column coverage');
      }
      const literals = [...queryText.matchAll(/"""[\s\S]*?"""|"(?:\\.|[^"\\])*"/g)].map(m => m[0]);
      if (!literals.some(literal => new RegExp(`\\b${table}\\b`).test(literal))) {
        throw new Error(`${table}: missing table reference`);
      }
    }
    if (entry.rowShape === 'MAPPED_ROW') {
      if (entry.modelSymbol !== 'Map<String,Object>' || !source(entry.modelSource).compact.includes('Map<String,Object>')) throw new Error(`${table}: missing mapped row representation`);
    } else if (['RECORD', 'ENUM'].includes(entry.rowShape)) {
      if (!/^[A-Za-z][A-Za-z0-9_]*$/.test(entry.modelSymbol)
          || !new RegExp(`\\b${entry.rowShape.toLowerCase()}\\s+${entry.modelSymbol}\\b`).test(source(entry.modelSource).code)) throw new Error(`${table}: missing concrete model`);
    } else if (entry.rowShape !== 'SQL_COLUMNS') throw new Error(`${table}: unknown row shape`);
    owners.add(table);
  }
  return owners;
}

/** Group direct queries by production source, keeping the SQL adapter and row model explicit. */
export function queryMappings(groups) {
  const mappings = Object.create(null);
  for (const [querySource, {owner = querySource, tables}] of Object.entries(groups)) {
    for (const [table, mapping] of Object.entries(tables)) {
      if (Object.hasOwn(mappings, table)) throw new Error(table + ': duplicate SQL mapping');
      const [modelSource, symbol] = Array.isArray(mapping) ? mapping : [querySource, mapping];
      const rowShape = symbol === 'columns' ? 'SQL_COLUMNS' : symbol === 'map' ? 'MAPPED_ROW' : 'RECORD';
      const modelSymbol = symbol === 'map' ? 'Map<String,Object>' : symbol;
      mappings[table] = { owner, querySource, rowShape, modelSource, modelSymbol, direct: true };
    }
  }
  return mappings;
}
