import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  computed,
  effect,
  inject,
  input,
  output,
  viewChild,
} from '@angular/core';
import type { Core, ElementDefinition, StylesheetJson } from 'cytoscape';
import { Lineage } from '../../core/api/api.models';
import { layoutLineage } from './lineage-layout';

const STYLE: StylesheetJson = [
  {
    selector: 'node',
    style: {
      shape: 'round-rectangle',
      width: 136,
      height: 38,
      'background-color': '#ffffff',
      'border-width': 1,
      'border-color': '#9aa0ae',
      label: 'data(label)',
      'text-wrap': 'wrap',
      'text-max-width': '128px',
      'text-valign': 'center',
      'text-halign': 'center',
      'font-size': 9,
      'font-family': 'Segoe UI, Roboto, Arial, sans-serif',
      color: '#1f2333',
    },
  },
  { selector: 'node[type = "source"]', style: { 'background-color': '#fdf1d2', 'border-color': '#e0a53a' } },
  {
    selector: 'node.focus',
    style: { 'background-color': '#e7e7f5', 'border-color': '#2b2b6b', 'border-width': 2, 'font-weight': 'bold' },
  },
  { selector: 'node.selected', style: { 'border-color': '#5552d6', 'border-width': 3, 'underlay-color': '#5552d6', 'underlay-opacity': 0.12, 'underlay-padding': 4 } },
  {
    selector: 'edge',
    style: {
      width: 1,
      'line-color': '#a7acb8',
      'curve-style': 'straight',
      'target-arrow-shape': 'triangle',
      'target-arrow-color': '#a7acb8',
      'arrow-scale': 0.7,
    },
  },
];

/** Cytoscape.js lineage graph (lazy-loaded). Clicking a node emits its id. The table below the graph is the accessible equivalent. */
@Component({
  selector: 'dt-lineage-graph',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div #host class="dt-graph" role="img" [attr.aria-label]="summary()"></div>`,
  styles: `.dt-graph { width: 100%; height: 280px; }`,
})
export class LineageGraph {
  readonly lineage = input.required<Lineage>();
  readonly selectedId = input<string | null>(null);
  readonly selectNode = output<string>();

  private readonly host = viewChild.required<ElementRef<HTMLDivElement>>('host');
  private cy: Core | null = null;

  protected readonly summary = computed(() => {
    const l = this.lineage();
    const focus = l.nodes.find((n) => n.id === l.focus);
    return `Lineage graph for ${focus?.name ?? 'the dataset'}: ${l.nodes.length} nodes and ${l.edges.length} links. The same information is in the table below.`;
  });

  constructor() {
    inject(DestroyRef).onDestroy(() => this.cy?.destroy());
    effect(() => void this.render(this.lineage()));
    effect(() => {
      const id = this.selectedId();
      if (!this.cy) return;
      this.cy.nodes().removeClass('selected');
      if (id) this.cy.getElementById(id).addClass('selected');
    });
  }

  private async render(lineage: Lineage): Promise<void> {
    const { default: cytoscape } = await import('cytoscape');
    const placed = layoutLineage(lineage);
    const elements: ElementDefinition[] = [
      ...placed.map((p) => ({
        group: 'nodes' as const,
        data: { id: p.node.id, label: `${p.node.name}\n${p.node.id === lineage.focus ? 'Selected' : p.node.subtitle}`, type: p.node.type },
        position: { x: p.x, y: p.y },
        classes: [p.node.id === lineage.focus ? 'focus' : '', p.node.id === this.selectedId() ? 'selected' : ''].join(' ').trim(),
      })),
      ...lineage.edges.map((e, i) => ({ group: 'edges' as const, data: { id: `e${i}`, source: e.from, target: e.to } })),
    ];
    this.cy?.destroy();
    this.cy = cytoscape({
      container: this.host().nativeElement,
      elements,
      style: STYLE,
      layout: { name: 'preset', fit: true, padding: 20 },
      autoungrabify: true,
      boxSelectionEnabled: false,
      minZoom: 0.4,
      maxZoom: 2,
    });
    this.cy.on('tap', 'node', (evt) => this.selectNode.emit(evt.target.id() as string));
  }
}
