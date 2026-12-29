import { Lineage } from '../../core/api/api.models';
import { COLUMN_GAP, layoutLineage, neighbours } from './lineage-layout';

const node = (id: string, type: 'source' | 'job' | 'dataset' | 'report') => ({ id, name: id, type, subtitle: '', datasetId: null });

/** The lineage of gold.fact_vendor_spend from the mock-up (screen 3). */
const VENDOR_SPEND: Lineage = {
  focus: 'gold',
  nodes: [
    node('sap', 'source'),
    node('oracle', 'source'),
    node('vendor', 'source'),
    node('silver.invoice_line', 'job'),
    node('silver.vendor', 'job'),
    node('gold', 'dataset'),
    node('spend', 'report'),
    node('scorecard', 'report'),
  ],
  edges: [
    { from: 'sap', to: 'silver.invoice_line' },
    { from: 'oracle', to: 'silver.invoice_line' },
    { from: 'vendor', to: 'silver.vendor' },
    { from: 'silver.invoice_line', to: 'gold' },
    { from: 'silver.vendor', to: 'gold' },
    { from: 'gold', to: 'spend' },
    { from: 'gold', to: 'scorecard' },
  ],
};

describe('layoutLineage', () => {
  it('places sources, jobs, the dataset and reports left to right', () => {
    const placed = layoutLineage(VENDOR_SPEND);
    const colOf = (id: string) => placed.find((p) => p.node.id === id)!.column;
    expect(['sap', 'oracle', 'vendor'].map(colOf)).toEqual([0, 0, 0]);
    expect(colOf('silver.invoice_line')).toBe(1);
    expect(colOf('gold')).toBe(2);
    expect(colOf('spend')).toBe(3);
    expect(placed.find((p) => p.node.id === 'spend')!.x).toBe(3 * COLUMN_GAP);
  });

  it('centres short columns against the tallest one', () => {
    const placed = layoutLineage(VENDOR_SPEND);
    const ys = (col: number) => placed.filter((p) => p.column === col).map((p) => p.y);
    const mid = (v: number[]) => (Math.min(...v) + Math.max(...v)) / 2;
    expect(mid(ys(2))).toBeCloseTo(mid(ys(0)));
  });

  it('puts reports in the right-most column and survives cycles', () => {
    const l: Lineage = {
      focus: 'a',
      nodes: [node('a', 'dataset'), node('b', 'dataset'), node('c', 'job'), node('r', 'report')],
      edges: [{ from: 'a', to: 'r' }, { from: 'a', to: 'c' }, { from: 'c', to: 'b' }, { from: 'b', to: 'a' }],
    };
    const placed = layoutLineage(l);
    const max = Math.max(...placed.map((p) => p.column));
    expect(placed.find((p) => p.node.id === 'r')!.column).toBe(max);
    expect(placed).toHaveLength(4);
  });
});

describe('neighbours', () => {
  it('lists upstream and downstream nodes for the table view', () => {
    const n = neighbours(VENDOR_SPEND);
    expect(n.get('gold')!.upstream.map((x) => x.id)).toEqual(['silver.invoice_line', 'silver.vendor']);
    expect(n.get('gold')!.downstream.map((x) => x.id)).toEqual(['spend', 'scorecard']);
    expect(n.get('sap')!.upstream).toEqual([]);
  });
});
