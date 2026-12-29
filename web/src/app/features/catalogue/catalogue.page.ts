import { httpResource } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, computed, effect, inject, input, linkedSignal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatPaginatorModule, PageEvent } from '@angular/material/paginator';
import { Router } from '@angular/router';
import { AgGridAngular } from 'ag-grid-angular';
import { ColDef, RowClickedEvent } from 'ag-grid-community';
import { DatasetSummary, SearchResult } from '../../core/api/api.models';
import { errorMessage } from '../../core/api/api.service';
import { AppConfigService } from '../../core/config/app-config';
import { freshnessText, humanise } from '../../core/format/format';
import { BASE_GRID_OPTIONS, DEFAULT_COL_DEF, DT_GRID_THEME, PillCellRenderer, ScoreCellRenderer } from '../../shared/grid/grid';
import { Icon } from '../../shared/icon';
import { PageTitle } from '../../shared/page-title';
import { StateView } from '../../shared/state-view';
import { FacetList } from './facet-list';

export const PAGE_SIZE = 25;

/** Screen 1: Data catalogue. Finds trusted datasets with quality, owner and freshness shown together (FR-1, FR-2). */
@Component({
  selector: 'dt-catalogue-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    FormsModule,
    MatButtonModule,
    MatFormFieldModule,
    MatInputModule,
    MatPaginatorModule,
    AgGridAngular,
    FacetList,
    StateView,
    Icon,
  ],
  templateUrl: './catalogue.page.html',
  styles: `
    .dt-search { display: flex; gap: 8px; align-items: center; padding: 12px 16px 0; flex-wrap: wrap; }
    .dt-search mat-form-field { flex: 1; min-width: 220px; }
    .dt-filters { padding: 10px 14px 12px; }
    .dt-filters__title { font-size: 14px; font-weight: 700; margin: 4px 0 2px; display: flex; justify-content: space-between; align-items: center; }
    .dt-matches { display: flex; flex-wrap: wrap; gap: 6px 16px; padding: 0 16px 8px; font-size: 13px; }
    .dt-matches dfn { font-style: normal; font-weight: 600; }
  `,
})
export class CataloguePage {
  private readonly cfg = inject(AppConfigService);
  private readonly router = inject(Router);

  // Query parameters (bound by the router).
  readonly q = input<string | undefined>();
  readonly domain = input<string | undefined>();
  readonly certification = input<string | undefined>();
  readonly source = input<string | undefined>();
  readonly page = input<string | undefined>();

  protected readonly searchText = linkedSignal(() => this.q() ?? '');
  protected readonly pageIndex = computed(() => Math.max(0, Number(this.page() ?? 0) || 0));

  protected readonly result = httpResource<SearchResult>(() => ({
    url: this.cfg.api('/search'),
    params: clean({
      q: this.q() ?? '',
      domain: this.domain(),
      certification: this.certification(),
      source: this.source(),
      page: this.pageIndex(),
      size: PAGE_SIZE,
    }),
  }));

  protected readonly rows = computed(() => (this.result.hasValue() ? this.result.value().items : []));
  protected readonly total = computed(() => (this.result.hasValue() ? this.result.value().total : 0));
  protected readonly facets = computed(() =>
    this.result.hasValue() ? this.result.value().facets : { domain: [], certification: [], source: [] },
  );
  protected readonly terms = computed(() => (this.result.hasValue() ? (this.result.value().terms ?? []) : []));
  protected readonly owners = computed(() => (this.result.hasValue() ? (this.result.value().owners ?? []) : []));
  protected readonly anyFilter = computed(() => !!(this.domain() || this.certification() || this.source()));
  protected readonly heading = computed(() => {
    const q = (this.q() ?? '').trim();
    return q ? `Search results for "${q}" (${this.total()})` : `All datasets (${this.total()})`;
  });

  protected readonly theme = DT_GRID_THEME;
  protected readonly defaultColDef = DEFAULT_COL_DEF;
  protected readonly gridOptions = { ...BASE_GRID_OPTIONS, tooltipShowDelay: 300 };
  protected readonly rowId = (p: { data: DatasetSummary }) => p.data.id;

  protected readonly columns: ColDef<DatasetSummary>[] = [
    { field: 'qualifiedName', headerName: 'Dataset', minWidth: 190, flex: 1.6, cellClass: 'dt-dataset-cell' },
    { field: 'description', headerName: 'Description', minWidth: 180, flex: 1.6, tooltipField: 'description' },
    { field: 'owner', headerName: 'Owner', minWidth: 140, flex: 1.2 },
    { field: 'qualityScore', headerName: 'Quality', width: 96, cellRenderer: ScoreCellRenderer },
    {
      field: 'certification',
      headerName: 'Status',
      width: 130,
      cellRenderer: PillCellRenderer,
      tooltipValueGetter: (p) => humanise(p.value as string),
    },
    {
      field: 'freshnessHours',
      headerName: 'Freshness',
      width: 110,
      valueFormatter: (p) => freshnessText(p.value as number | null),
      tooltipValueGetter: (p) => (p.data?.lastLoadAt ? `Last load ${new Date(p.data.lastLoadAt).toLocaleString('en-AU')}` : null),
    },
  ];

  constructor() {
    const title = inject(PageTitle);
    effect(() => title.set('Data catalogue'));
  }

  protected search(): void {
    this.navigate({ q: this.searchText().trim() || null, page: null });
  }

  protected setFacet(key: 'domain' | 'certification' | 'source', value: string | null): void {
    this.navigate({ [key]: value, page: null });
  }

  protected clearFilters(): void {
    this.navigate({ domain: null, certification: null, source: null, page: null });
  }

  protected onPage(e: PageEvent): void {
    this.navigate({ page: e.pageIndex || null });
  }

  protected open(e: RowClickedEvent<DatasetSummary>): void {
    if (e.data) void this.router.navigate(['/datasets', e.data.id]);
  }

  protected keyOpen(e: { event?: Event | null; data?: DatasetSummary }): void {
    const ke = e.event as KeyboardEvent | null;
    if (ke?.key === 'Enter' && e.data) void this.router.navigate(['/datasets', e.data.id]);
  }

  protected errorText(): string {
    return errorMessage(this.result.error());
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }
}

function clean(params: Record<string, string | number | undefined | null>): Record<string, string | number> {
  const out: Record<string, string | number> = {};
  for (const [k, v] of Object.entries(params)) if (v !== undefined && v !== null) out[k] = v;
  return out;
}
