import { ChangeDetectionStrategy, Component, input } from '@angular/core';

/** KPI card as in the quality scorecard mock-up: label, big value, sub line. */
@Component({
  selector: 'dt-kpi',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'dt-card dt-kpi', role: 'group', '[attr.aria-label]': 'label()' },
  template: `
    <div class="dt-kpi__label">{{ label() }}</div>
    @if (loading()) {
      <div class="dt-kpi__value dt-kpi__value--loading" aria-hidden="true"></div>
    } @else {
      <div class="dt-kpi__value dt-num">{{ value() }}</div>
    }
    <div class="dt-kpi__sub" [class.dt-bad-text]="tone() === 'bad'">{{ sub() }}</div>
  `,
  styles: `
    :host { display: block; padding: 14px 14px 12px; }
    .dt-kpi__label { font-size: 12px; color: var(--dt-text-muted); }
    .dt-kpi__value { font-size: 26px; font-weight: 700; line-height: 1.3; }
    .dt-kpi__value--loading { height: 30px; width: 60px; background: #eef0f4; border-radius: 4px; }
    .dt-kpi__sub { font-size: 12px; color: var(--dt-text-muted); }
  `,
})
export class KpiTile {
  readonly label = input.required<string>();
  readonly value = input<string>('—');
  readonly sub = input<string>('');
  readonly tone = input<'bad' | null>(null);
  readonly loading = input(false);
}
