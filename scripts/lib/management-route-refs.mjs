/** Only the imported management wrapper maps a literal first argument to ROUTES[page]. */
export function managementRouteRefs(text, aliases) {
  const imported = /import\s*\{([^}]+)\}\s*from\s*['"]@\/shared\/management['"]/g;
  const names = [];
  for (const match of text.matchAll(imported)) {
    for (const spec of match[1].split(',')) {
      const binding = spec.trim().match(/^managementGo(?:\s+as\s+(\w+))?$/);
      if (binding) names.push(binding[1] || 'managementGo');
    }
  }
  const routes = new Set();
  for (const name of names) {
    for (const match of text.matchAll(new RegExp(`\\b${name}\\s*\\(\\s*(['"])(\\w+)\\1\\s*(?=[,)])`, 'g'))) {
      for (const [page, alias] of aliases) if (alias === match[2]) routes.add(page);
    }
  }
  return routes;
}

export function managementRouteRef(text, key) {
  return managementRouteRefs(text, new Map([[key, key]])).has(key);
}
