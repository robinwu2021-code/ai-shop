export const withoutJavaComments = (src) => src.replace(
  /"""[\s\S]*?"""|"(?:\\.|[^"\\])*"|\/\/[^\n]*|\/\*[\s\S]*?\*\//g,
  (token) => token.startsWith('"') ? token : " ",
);

/** Read the first Java call argument, respecting quotes and nested calls. */
function firstArgument(src, start) {
  let depth = 0;
  let quoted = false;
  for (let i = start; i < src.length; i++) {
    const ch = src[i];
    if (quoted) {
      if (ch === "\\") i++;
      else if (ch === '"') quoted = false;
    } else if (ch === '"') quoted = true;
    else if (ch === "(") depth++;
    else if (ch === ")") {
      if (!depth) return src.slice(start, i);
      depth--;
    } else if (ch === "," && !depth) return src.slice(start, i);
  }
  return "";
}

/** Expand string concatenation only; SQL parameters and mapper arguments are never part of SQL. */
function sqlForTable(src, table) {
  const clean = withoutJavaComments(src).replace(/"""([\s\S]*?)"""/g, (_, text) => JSON.stringify(text.replace(/\s+/g, " ")));
  const variables = new Map();
  // LoginTicketServiceImpl selects one of two literal table names for the same parameterized SQL.
  if (table === "usr_login_ticket" && /return\s+formalTickets\s*\?\s*"auth_ticket"\s*:\s*"usr_login_ticket";/.test(clean))
    variables.set("ticketTable", table);
  const prefix = table.match(/^(sys|inv)_outbox_/);
  if (prefix && clean.includes(`("${prefix[1]}")`)) variables.set("source.prefix", prefix[1]);
  if (table === "inv_event_consumed" && clean.includes('"inv_event_consumed".equals(inbox)'))
    variables.set("inbox", table);
  const expand = (expression) => [...expression.matchAll(/"(?:\\.|[^"\\])*"|\b[a-zA-Z_]\w*(?:\.\w+)*\b/g)]
    .map((m) => m[0].startsWith('"') ? m[0].slice(1, -1) : variables.get(m[0]) ?? " ").join("");
  for (const match of clean.matchAll(/(?:String\s+|this\.)(\w+)\s*=\s*([^;]+);/g)) {
    variables.set(match[1], expand(match[2]));
  }
  const sql = [];
  for (const match of clean.matchAll(/(?:(?:jdbc|db|legacy\(\))\s*\.\s*\w+|@(?:org\.apache\.ibatis\.annotations\.)?(Select|Insert|Update|Delete))\s*\(/g)) {
    const expression = firstArgument(clean, match.index + match[0].length);
    const text = expand(expression).replace(/^\s*<script>/, "")
      .replace(/'(?:''|\\.|[^'])*'|--[^\n]*|\/\*[\s\S]*?\*\//g, " ");
    if (!/^\s*(SELECT|INSERT|UPDATE|DELETE)\b/i.test(text)) continue;
    if (!new RegExp(`(?:FROM|INTO|UPDATE)\\s+${table}\\b`, "i").test(text)) continue;
    sql.push(text);
  }
  return sql;
}

export function mappedSqlColumns(src, table) {
  // SQL string values and comments do not prove a column is mapped.
  const sql = sqlForTable(src, table).join("\n");
  return new Set([...sql.matchAll(/\b[a-z][a-z0-9_]*\b/g)].map((m) => m[0]));
}

export function hasSqlTableBinding(src, table) {
  return sqlForTable(src, table).length > 0;
}
