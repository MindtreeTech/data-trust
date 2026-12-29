import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatAutocompleteModule } from '@angular/material/autocomplete';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { DatasetSummary, Issue, Severity } from '../../core/api/api.models';
import { ApiService, errorMessage } from '../../core/api/api.service';

export interface NewIssueDialogData {
  datasetId?: string;
  datasetName?: string;
}

export const SEVERITIES: { value: Severity; label: string; sla: string }[] = [
  { value: 'CRITICAL', label: 'Critical', sla: '4 business hours' },
  { value: 'MEDIUM', label: 'Medium', sla: '3 business days' },
  { value: 'LOW', label: 'Low', sla: '10 business days' },
];

/** "New issue" / "Report issue": POST /issues. The owner is the dataset owner; the SLA follows the severity. */
@Component({
  selector: 'dt-new-issue-dialog',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, MatDialogModule, MatButtonModule, MatFormFieldModule, MatInputModule, MatSelectModule, MatAutocompleteModule],
  template: `
    <h2 mat-dialog-title>{{ data.datasetId ? 'Report issue' : 'New issue' }}</h2>
    <form (submit)="$event.preventDefault(); submit()">
      <mat-dialog-content class="dt-form">
        @if (data.datasetId) {
          <p class="dt-muted">Dataset: <strong>{{ data.datasetName }}</strong></p>
        } @else {
          <mat-form-field appearance="outline">
            <mat-label>Dataset</mat-label>
            <input
              matInput
              name="dataset"
              required
              [ngModel]="datasetText()"
              (ngModelChange)="onDatasetText($event)"
              [matAutocomplete]="auto"
              autocomplete="off"
            />
            <mat-autocomplete #auto="matAutocomplete" [displayWith]="display" (optionSelected)="pick($event.option.value)">
              @for (d of options(); track d.id) {
                <mat-option [value]="d">{{ d.qualifiedName }} <span class="dt-muted">· {{ d.owner }}</span></mat-option>
              }
            </mat-autocomplete>
            <mat-hint>Type part of the name and choose a dataset.</mat-hint>
          </mat-form-field>
        }
        <mat-form-field appearance="outline">
          <mat-label>Title</mat-label>
          <input matInput name="title" required maxlength="200" [ngModel]="title()" (ngModelChange)="title.set($event)" />
        </mat-form-field>
        <mat-form-field appearance="outline">
          <mat-label>Description</mat-label>
          <textarea matInput name="description" rows="3" [ngModel]="description()" (ngModelChange)="description.set($event)"></textarea>
        </mat-form-field>
        <mat-form-field appearance="outline">
          <mat-label>Severity</mat-label>
          <mat-select name="severity" [ngModel]="severity()" (ngModelChange)="severity.set($event)" required>
            @for (s of severities; track s.value) {
              <mat-option [value]="s.value">{{ s.label }} · SLA {{ s.sla }}</mat-option>
            }
          </mat-select>
        </mat-form-field>
        @if (error(); as e) {
          <div class="dt-banner dt-banner--bad" role="alert">{{ e }}</div>
        }
      </mat-dialog-content>
      <mat-dialog-actions class="dt-dialog-actions">
        <button mat-button type="button" mat-dialog-close>Cancel</button>
        <button mat-flat-button type="submit" [disabled]="busy() || !valid()">Create issue</button>
      </mat-dialog-actions>
    </form>
  `,
})
export class NewIssueDialog {
  protected readonly data = inject<NewIssueDialogData>(MAT_DIALOG_DATA);
  private readonly ref = inject<MatDialogRef<NewIssueDialog, Issue>>(MatDialogRef);
  private readonly api = inject(ApiService);

  protected readonly severities = SEVERITIES;
  protected readonly datasetId = signal(this.data.datasetId ?? '');
  protected readonly datasetText = signal('');
  protected readonly options = signal<DatasetSummary[]>([]);
  protected readonly title = signal('');
  protected readonly description = signal('');
  protected readonly severity = signal<Severity>('MEDIUM');
  protected readonly busy = signal(false);
  protected readonly error = signal<string | null>(null);
  private searchSeq = 0;
  protected readonly display = (d: DatasetSummary | string | null) => (typeof d === 'string' ? d : (d?.qualifiedName ?? ''));

  protected valid(): boolean {
    return !!this.datasetId() && this.title().trim().length > 0;
  }

  protected async onDatasetText(value: string | DatasetSummary): Promise<void> {
    if (typeof value !== 'string') return;
    this.datasetText.set(value);
    this.datasetId.set('');
    const q = value.trim();
    if (q.length < 2) {
      this.options.set([]);
      return;
    }
    const seq = ++this.searchSeq;
    try {
      const res = await this.api.searchDatasets(q);
      if (seq === this.searchSeq) this.options.set(res.items);
    } catch {
      if (seq === this.searchSeq) this.options.set([]);
    }
  }

  protected pick(d: DatasetSummary): void {
    this.datasetId.set(d.id);
    this.datasetText.set(d.qualifiedName);
  }

  protected async submit(): Promise<void> {
    if (!this.valid()) return;
    this.busy.set(true);
    this.error.set(null);
    try {
      const issue = await this.api.createIssue({
        title: this.title().trim(),
        description: this.description().trim(),
        datasetId: this.datasetId(),
        severity: this.severity(),
      });
      this.ref.close(issue);
    } catch (err) {
      this.error.set(errorMessage(err));
    } finally {
      this.busy.set(false);
    }
  }
}
