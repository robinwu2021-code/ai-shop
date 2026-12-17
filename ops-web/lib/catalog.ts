export function subjects(text: string): string[] {
  const ids = [...new Set(text.split(/[\s,，]+/).filter(Boolean))];
  if (!ids.length || ids.some(id => !/^[a-zA-Z0-9_-]{1,32}$/.test(id))) throw new Error("invalid_subject");
  return ids;
}

export function delta(old: string[], current: string[]) {
  return { added: current.filter(p => !old.includes(p)), removed: old.filter(p => !current.includes(p)) };
}
