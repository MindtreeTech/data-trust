import { httpResource } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, computed, effect, inject, input, linkedSignal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatSnackBar } from '@angular/material/snack-bar';
import { RouterLink } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { Approval, ChangeRow, DatasetDetail, ImpactRow, Issue, Lineage, LineageNode } from '../../core/api/api.models';
import { errorMessage } from '../../core/api/api.service';
import { AppConfigService } from '../../core/config/app-config';
import { FORMAT_PIPES } from '../../core/format/format.pipes';
import { humanise } from '../../core/format/format';
import { NewIssueDialog, NewIssueDialogData } from '../../shared/dialogs/new-issue-dialog';
import { RequestDialog, RequestDialogData } from '../../shared/dialogs/request-dialog';
import { PageTitle } from '../../shared/page-title';
import { Pill, ScorePill } from '../../shared/pill';
import { StateView } from '../../shared/state-view';
import { LineageGraph } from './lineage-graph';
import { neighbours } from './lineage-layout';

/** Screen 3: Lineage view. Where data came from and what a change would affect (FR-5). */
@Component({
  selector: 'dt-lineage-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink, MatButtonModule, Pill, ScorePill, StateView, LineageGraph, ...FORMAT_PIPES],
  templateUrl: './lineage.page.html',
  styles: `
    .dt-sel-actions { display: flex; gap: 8px; flex-wrap: wrap; margin-top: 12px; }
    .dt-changes { margin: 0; padding-left: 18px; font-size: 13px; line-height: 1.7; }
    .dt-node-type { text-transform: capitalize; }
    .dt-neigh { font-size: 12px; }
  `,
})
export class LineagePage {
  private readonly cfg = inject(AppConfigService);
  private readonly dialog = inject(MatDialog);
  private readonly snack = inject(MatSnackBar);

  /** Dataset id or qualified name (route parameter). */
  readonly id = input.required<string>();

  private readonly path = computed(() => `/datasets/${encodeURIComponent(this.id())}`);
  protected readonly lineage = httpResource<Lineage>(() => ({ url: this.cfg.api(`${this.path()}/lineage`), params: { depth: 2 } }));
  protected readonly impact = httpResource<ImpactRow[]>(() => this.cfg.api(`${this.path()}/impact`), { defaultValue: [] });
  protected readonly changes = httpResource<ChangeRow[]>(() => this.cfg.api(`${this.path()}/changes`), { defaultValue: [] });

  protected readonly l = computed(() => (this.lineage.hasValue() ? this.lineage.value() : null));
  protected readonly focusNode = computed(() => {
    const l = this.l();
    return l?.nodes.find((n) => n.id === l.focus) ?? null;
  });
  /** Selected node id: the focus dataset until the user picks another node. */
  protected readonly selectedId = linkedSignal(() => this.l()?.focus ?? null);
  protected readonly selected = computed<LineageNode | null>(
    () => this.l()?.nodes.find((n) => n.id === this.selectedId()) ?? null,
  );
  protected readonly selectedDataset = httpResource<DatasetDetail>(() => {
    const id = this.selected()?.datasetId;
    return id ? this.cfg.api(`/datasets/${encodeURIComponent(id)}`) : undefined;
  });
  protected readonly sd = computed(() =>
    this.selectedDataset.hasValue() && this.selected()?.datasetId ? this.selectedDataset.value() : null,
  );
  protected readonly links = computed(() => (this.l() ? neighbours(this.l()!) : new Map()));
  protected readonly tableRows = computed(() => {
    const l = this.l();
    if (!l) return [];
    const order: Record<string, number> = { source: 0, job: 1, dataset: 2, report: 3 };
    return [...l.nodes]
      .sort((a, b) => (order[a.type] ?? 9) - (order[b.type] ?? 9))
      .map((n) => ({
        node: n,
        upstream: (this.links().get(n.id)?.upstream ?? []).map((x: LineageNode) => x.name).join(', '),
        downstream: (this.links().get(n.id)?.downstream ?? []).map((x: LineageNode) => x.name).join(', '),
      }));
  });

  constructor() {
    const title = inject(PageTitle);
    effect(() => title.set(`Lineage: ${this.focusNode()?.name ?? this.id()}`));
  }

  protected select(id: string): void {
    this.selectedId.set(id);
  }

  protected typeLabel(n: LineageNode): string {
    return humanise(n.type);
  }

  protected errorText(r: { error(): unknown }): string {
    return errorMessage(r.error());
  }

  protected async requestAccess(): Promise<void> {
    const d = this.sd();
    if (!d) return;
    const ref = this.dialog.open<RequestDialog, RequestDialogData, Approval>(RequestDialog, {
      data: { type: 'ACCESS', datasetId: d.id, datasetName: d.qualifiedName },
      width: '520px',
      maxWidth: '95vw',
    });
    const a = await firstValueFrom(ref.afterClosed());
    if (a) this.snack.open(`Request ${a.id} sent to the owner.`, 'Close', { duration: 4000 });
  }

  protected async reportIssue(): Promise<void> {
    const d = this.sd();
    if (!d) return;
    const ref = this.dialog.open<NewIssueDialog, NewIssueDialogData, Issue>(NewIssueDialog, {
      data: { datasetId: d.id, datasetName: d.qualifiedName },
      width: '520px',
      maxWidth: '95vw',
    });
    const issue = await firstValueFrom(ref.afterClosed());
    if (issue) this.snack.open(`Issue ${issue.id} created.`, 'Close', { duration: 4000 });
  }
}
