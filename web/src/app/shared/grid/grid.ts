import { ChangeDetectionStrategy, Component, signal } from '@angular/core';
import type { ICellRendererAngularComp } from 'ag-grid-angular';
import {
  CellStyleModule,
  ClientSideRowModelModule,
  ColDef,
  GridOptions,
  ICellRendererParams,
  ModuleRegistry,
  RowAutoHeightModule,
  RowSelectionModule,
  RowStyleModule,
  TooltipModule,
  themeQuartz,
} from 'ag-grid-community';
import { Tone } from '../../core/format/format';
import { Pill, ScorePill } from '../pill';

// Register only the AG Grid Community features DataTrust uses (keeps lazy chunks small).
ModuleRegistry.registerModules([
  ClientSideRowModelModule,
  CellStyleModule,
  RowStyleModule,
  RowAutoHeightModule,
  RowSelectionModule,
  TooltipModule,
]);

/** Quartz theme tuned to the DataTrust mock-ups (white rows, thin dividers, navy accent). */
export const DT_GRID_THEME = themeQuartz.withParams({
  accentColor: '#2b2b6b',
  foregroundColor: '#1f2333',
  headerTextColor: '#474d5e',
  headerBackgroundColor: '#ffffff',
  headerFontWeight: 600,
  borderColor: '#e3e5ec',
  rowBorder: { color: '#eef0f4' },
  wrapperBorder: false,
  wrapperBorderRadius: 0,
  fontFamily: 'inherit',
  fontSize: 13,
  headerFontSize: 13,
  rowHeight: 38,
  headerHeight: 38,
  spacing: 6,
  oddRowBackgroundColor: '#ffffff',
  selectedRowBackgroundColor: '#e7e7f5',
});

export const DEFAULT_COL_DEF: ColDef = {
  sortable: true,
  resizable: true,
  filter: false,
  suppressMovable: true,
  minWidth: 80,
};

export const BASE_GRID_OPTIONS: GridOptions = {
  animateRows: false,
  enableCellTextSelection: true,
  ensureDomOrder: true,
  domLayout: 'autoHeight',
  suppressCellFocus: false,
  overlayNoRowsTemplate: '<span class="dt-muted">No results.</span>',
};

export interface PillRendererParams extends ICellRendererParams {
  labelFn?: (params: ICellRendererParams) => string;
  toneFn?: (params: ICellRendererParams) => Tone;
}

/** AG Grid cell renderer: status pill with text. */
@Component({
  selector: 'dt-pill-cell',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [Pill],
  template: `@if (status() || label()) {<dt-pill [status]="status()" [label]="label()" [tone]="tone()" />}`,
})
export class PillCellRenderer implements ICellRendererAngularComp {
  protected readonly status = signal<string | null>(null);
  protected readonly label = signal<string | null>(null);
  protected readonly tone = signal<Tone | null>(null);

  agInit(params: PillRendererParams): void {
    this.apply(params);
  }

  refresh(params: PillRendererParams): boolean {
    this.apply(params);
    return true;
  }

  private apply(params: PillRendererParams): void {
    this.status.set(params.value == null ? null : String(params.value));
    this.label.set(params.labelFn ? params.labelFn(params) : null);
    this.tone.set(params.toneFn ? params.toneFn(params) : null);
  }
}

/** AG Grid cell renderer: quality score pill. */
@Component({
  selector: 'dt-score-cell',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ScorePill],
  template: `<dt-score [score]="score()" />`,
})
export class ScoreCellRenderer implements ICellRendererAngularComp {
  protected readonly score = signal<number | null>(null);

  agInit(params: ICellRendererParams): void {
    this.score.set(params.value as number | null);
  }

  refresh(params: ICellRendererParams): boolean {
    this.agInit(params);
    return true;
  }
}
