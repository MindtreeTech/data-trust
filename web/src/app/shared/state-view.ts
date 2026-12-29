import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { Icon } from './icon';

/** Loading, error and empty states used inside cards. */
@Component({
  selector: 'dt-state',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatButtonModule, MatProgressSpinnerModule, Icon],
  template: `
    @switch (kind()) {
      @case ('loading') {
        <div class="dt-state" role="status" aria-live="polite">
          <mat-spinner diameter="26" />
          <span>{{ message() || 'Loading…' }}</span>
        </div>
      }
      @case ('error') {
        <div class="dt-state dt-state--error" role="alert">
          <dt-icon name="warning" />
          <span>{{ message() || 'Could not load this information.' }}</span>
          <button mat-stroked-button type="button" (click)="retry.emit()">Try again</button>
        </div>
      }
      @default {
        <div class="dt-state" role="status">
          <dt-icon name="info" />
          <span>{{ message() || 'Nothing to show.' }}</span>
        </div>
      }
    }
  `,
  styles: `
    .dt-state { display: flex; align-items: center; justify-content: center; gap: 12px; padding: 28px 16px; color: var(--dt-text-muted); flex-wrap: wrap; text-align: center; }
    .dt-state--error { color: var(--dt-bad); }
  `,
})
export class StateView {
  readonly kind = input<'loading' | 'error' | 'empty'>('loading');
  readonly message = input<string | null>(null);
  readonly retry = output<void>();
}
