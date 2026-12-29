import { httpResource } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, computed, effect, inject, input } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatSnackBar } from '@angular/material/snack-bar';
import { Router, RouterLink } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { Approval, DatasetDetail, DatasetQuality, Issue } from '../../core/api/api.models';
import { errorMessage } from '../../core/api/api.service';
import { AppConfigService } from '../../core/config/app-config';
import { FORMAT_PIPES } from '../../core/format/format.pipes';
import { freshnessText } from '../../core/format/format';
import { DimensionBars, ScoreTrend } from '../../shared/chart/quality-charts';
import { NewIssueDialog, NewIssueDialogData } from '../../shared/dialogs/new-issue-dialog';
import { RequestDialog, RequestDialogData } from '../../shared/dialogs/request-dialog';
import { Pill, ScorePill } from '../../shared/pill';
import { PageTitle } from '../../shared/page-title';
import { StateView } from '../../shared/state-view';

/** Dataset detail: profile, schema, freshness, quality trend and rules, with access / issue / certification actions. */
@Component({
  selector: 'dt-dataset-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink, MatButtonModule, Pill, ScorePill, StateView, ScoreTrend, DimensionBars, ...FORMAT_PIPES],
  templateUrl: './dataset.page.html',
  styles: `
    .dt-ds-head { display: flex; flex-wrap: wrap; gap: 10px; align-items: center; margin-bottom: 14px; }
    .dt-ds-head h2 { margin: 0; font-size: 18px; }
    .dt-ds-desc { margin: 0 0 14px; color: var(--dt-text-muted); }
    .dt-fresh--late { color: var(--dt-bad); font-weight: 600; }
    .dt-terms { margin: 0; padding-left: 18px; font-size: 13px; }
    .dt-personal { font-size: 12px; }
  `,
})
export class DatasetPage {
  private readonly cfg = inject(AppConfigService);
  private readonly dialog = inject(MatDialog);
  private readonly snack = inject(MatSnackBar);
  private readonly router = inject(Router);

  readonly id = input.required<string>();

  protected readonly dataset = httpResource<DatasetDetail>(() => this.cfg.api(`/datasets/${encodeURIComponent(this.id())}`));
  protected readonly quality = httpResource<DatasetQuality>(() => ({
    url: this.cfg.api(`/datasets/${encodeURIComponent(this.id())}/quality`),
    params: { days: 90 },
  }));

  protected readonly d = computed(() => (this.dataset.hasValue() ? this.dataset.value() : null));
  protected readonly q = computed(() => (this.quality.hasValue() ? this.quality.value() : null));
  protected readonly isLate = computed(() => {
    const d = this.d();
    return !!d && d.freshnessHours != null && d.freshnessSlaHours != null && d.freshnessHours > d.freshnessSlaHours;
  });
  protected readonly freshness = computed(() => freshnessText(this.d()?.freshnessHours));

  constructor() {
    const title = inject(PageTitle);
    effect(() => title.set(this.d()?.qualifiedName ?? 'Dataset'));
  }

  protected errorText(r: { error(): unknown }): string {
    return errorMessage(r.error());
  }

  protected async requestAccess(): Promise<void> {
    await this.request('ACCESS');
  }

  protected async requestCertification(): Promise<void> {
    await this.request('CERTIFICATION');
  }

  protected async reportIssue(): Promise<void> {
    const d = this.d();
    if (!d) return;
    const ref = this.dialog.open<NewIssueDialog, NewIssueDialogData, Issue>(NewIssueDialog, {
      data: { datasetId: d.id, datasetName: d.qualifiedName },
      width: '520px',
      maxWidth: '95vw',
    });
    const issue = await firstValueFrom(ref.afterClosed());
    if (issue) {
      const s = this.snack.open(`Issue ${issue.id} created.`, 'Open', { duration: 5000 });
      s.onAction().subscribe(() => void this.router.navigate(['/issues'], { queryParams: { id: issue.id } }));
    }
  }

  private async request(type: RequestDialogData['type']): Promise<void> {
    const d = this.d();
    if (!d) return;
    const ref = this.dialog.open<RequestDialog, RequestDialogData, Approval>(RequestDialog, {
      data: { type, datasetId: d.id, datasetName: d.qualifiedName },
      width: '520px',
      maxWidth: '95vw',
    });
    const approval = await firstValueFrom(ref.afterClosed());
    if (approval) this.snack.open(`Request ${approval.id} sent to the owner.`, 'Close', { duration: 4000 });
  }
}
