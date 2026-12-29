import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { Approval, ApprovalType } from '../../core/api/api.models';
import { ApiService, errorMessage } from '../../core/api/api.service';

export interface RequestDialogData {
  type: Extract<ApprovalType, 'ACCESS' | 'CERTIFICATION'>;
  datasetId: string;
  datasetName: string;
}

export const ACCESS_ROLES = [
  { value: 'analyst', label: 'Analyst (read)' },
  { value: 'export', label: 'Export (read and download)' },
  { value: 'engineer', label: 'Engineer (read and change)' },
];

/** Request access to, or certification of, a dataset (POST /approvals). The owner decides. */
@Component({
  selector: 'dt-request-dialog',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, MatDialogModule, MatButtonModule, MatFormFieldModule, MatInputModule, MatSelectModule],
  template: `
    <h2 mat-dialog-title>{{ data.type === 'ACCESS' ? 'Request access' : 'Request certification' }}</h2>
    <form (submit)="$event.preventDefault(); submit()">
      <mat-dialog-content class="dt-form">
        <p class="dt-muted">Dataset: <strong>{{ data.datasetName }}</strong></p>
        @if (data.type === 'ACCESS') {
          <mat-form-field appearance="outline">
            <mat-label>Role</mat-label>
            <mat-select name="role" [ngModel]="role()" (ngModelChange)="role.set($event)" required>
              @for (r of roles; track r.value) {
                <mat-option [value]="r.value">{{ r.label }}</mat-option>
              }
            </mat-select>
          </mat-form-field>
        } @else {
          <p>The steward checks: named owner, description, classification, lineage, active critical checks, 30-day score of 90 or more, and no open critical issues.</p>
        }
        <mat-form-field appearance="outline">
          <mat-label>Justification</mat-label>
          <textarea matInput name="justification" rows="3" required [ngModel]="justification()" (ngModelChange)="justification.set($event)"></textarea>
          <mat-hint>Why you need this. The owner sees it.</mat-hint>
        </mat-form-field>
        @if (error(); as e) {
          <div class="dt-banner dt-banner--bad" role="alert">{{ e }}</div>
        }
      </mat-dialog-content>
      <mat-dialog-actions class="dt-dialog-actions">
        <button mat-button type="button" mat-dialog-close>Cancel</button>
        <button mat-flat-button type="submit" [disabled]="busy() || !valid()">Send request</button>
      </mat-dialog-actions>
    </form>
  `,
})
export class RequestDialog {
  protected readonly data = inject<RequestDialogData>(MAT_DIALOG_DATA);
  private readonly ref = inject<MatDialogRef<RequestDialog, Approval>>(MatDialogRef);
  private readonly api = inject(ApiService);

  protected readonly roles = ACCESS_ROLES;
  protected readonly role = signal('analyst');
  protected readonly justification = signal('');
  protected readonly busy = signal(false);
  protected readonly error = signal<string | null>(null);

  protected valid(): boolean {
    return this.justification().trim().length > 0 && (this.data.type !== 'ACCESS' || !!this.role());
  }

  protected async submit(): Promise<void> {
    if (!this.valid()) return;
    this.busy.set(true);
    this.error.set(null);
    try {
      const isAccess = this.data.type === 'ACCESS';
      const result = await this.api.createApproval({
        type: this.data.type,
        datasetId: this.data.datasetId,
        summary: isAccess ? `${this.role()} role` : 'Certification',
        detail: isAccess ? { role: this.role() } : {},
        justification: this.justification().trim(),
      });
      this.ref.close(result);
    } catch (err) {
      this.error.set(errorMessage(err));
    } finally {
      this.busy.set(false);
    }
  }
}
