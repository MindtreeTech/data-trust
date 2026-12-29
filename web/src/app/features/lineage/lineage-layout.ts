import { Lineage, LineageNode } from '../../core/api/api.models';

export interface PlacedNode {
  node: LineageNode;
  column: number;
  row: number;
  x: number;
  y: number;
}

export const COLUMN_GAP = 190;
export const ROW_GAP = 64;

/**
 * Left-to-right layered layout: a node's column is the longest path from any root (sources on the left,
 * reports on the right, as in the lineage mock-up). Rows are centred per column. Cycles are tolerated.
 */
export function layoutLineage(lineage: Lineage): PlacedNode[] {
  const ids = new Set(lineage.nodes.map((n) => n.id));
  const incoming = new Map<string, string[]>();
  for (const n of lineage.nodes) incoming.set(n.id, []);
  for (const e of lineage.edges) {
    if (ids.has(e.from) && ids.has(e.to) && e.from !== e.to) incoming.get(e.to)!.push(e.from);
  }

  const column = new Map<string, number>();
  const visiting = new Set<string>();
  const depth = (id: string): number => {
    const known = column.get(id);
    if (known !== undefined) return known;
    if (visiting.has(id)) return 0; // cycle guard
    visiting.add(id);
    const parents = incoming.get(id) ?? [];
    const d = parents.length ? Math.max(...parents.map(depth)) + 1 : 0;
    visiting.delete(id);
    column.set(id, d);
    return d;
  };
  for (const n of lineage.nodes) depth(n.id);

  // Reports always sit in the right-most column.
  const maxCol = Math.max(0, ...column.values());
  for (const n of lineage.nodes) if (n.type === 'report') column.set(n.id, Math.max(column.get(n.id)!, maxCol));

  const byColumn = new Map<number, LineageNode[]>();
  for (const n of lineage.nodes) {
    const c = column.get(n.id)!;
    if (!byColumn.has(c)) byColumn.set(c, []);
    byColumn.get(c)!.push(n);
  }
  const tallest = Math.max(1, ...[...byColumn.values()].map((l) => l.length));

  const placed: PlacedNode[] = [];
  for (const [c, list] of [...byColumn.entries()].sort((a, b) => a[0] - b[0])) {
    const offset = ((tallest - list.length) * ROW_GAP) / 2;
    list.forEach((node, row) => {
      placed.push({ node, column: c, row, x: c * COLUMN_GAP, y: offset + row * ROW_GAP });
    });
  }
  return placed;
}

/** Upstream and downstream neighbour names per node, for the accessible table version of the graph. */
export function neighbours(lineage: Lineage): Map<string, { upstream: LineageNode[]; downstream: LineageNode[] }> {
  const byId = new Map(lineage.nodes.map((n) => [n.id, n]));
  const out = new Map<string, { upstream: LineageNode[]; downstream: LineageNode[] }>();
  for (const n of lineage.nodes) out.set(n.id, { upstream: [], downstream: [] });
  for (const e of lineage.edges) {
    const from = byId.get(e.from);
    const to = byId.get(e.to);
    if (!from || !to) continue;
    out.get(to.id)!.upstream.push(from);
    out.get(from.id)!.downstream.push(to);
  }
  return out;
}
