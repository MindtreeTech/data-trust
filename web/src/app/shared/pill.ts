import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { Tone, humanise, scoreText, scoreTone, toneFor } from '../core/format/format';

/**
 * Pill badge used for certification, severity, status and risk. Colour is never the only cue:
 * the pill always shows text. Text/background pairs meet WCAG 2.2 AA (≥ 4.5:1).
 */
@Component({
  selector: 'dt-pill',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { '[class]': "'dt-pill dt-pill--' + resolvedTone()" },
  template: `{{ text() }}`,
  styles: `
    :host { display: inline-block; padding: 1px 9px; border-radius: 999px; font-size: 12px; font-weight: 600; line-height: 18px; white-space: nowrap; }
    :host(.dt-pill--good) { background: var(--dt-good-bg); color: var(--dt-good); }
    :host(.dt-pill--warn) { background: var(--dt-warn-bg); color: var(--dt-warn); }
    :host(.dt-pill--bad) { background: var(--dt-bad-bg); color: var(--dt-bad); }
    :host(.dt-pill--neutral) { background: var(--dt-neutral-bg); color: var(--dt-neutral); }
    :host(.dt-pill--info) { background: var(--dt-info-bg); color: var(--dt-info); }
    :host(.dt-pill--teal) { background: var(--dt-teal-bg); color: var(--dt-teal); }
  `,
})
export class Pill {
  /** Status code from the API, e.g. CERTIFIED, CRITICAL, FIX_IN_TEST. */
  readonly status = input<string | null>(null);
  /** Text override; defaults to the humanised status. */
  readonly label = input<string | null>(null);
  /** Tone override; defaults to the tone for `status`. */
  readonly tone = input<Tone | null>(null);

  protected readonly resolvedTone = computed(() => this.tone() ?? toneFor(this.status()));
  protected readonly text = computed(() => this.label() ?? humanise(this.status()));
}

/** Quality score pill: green ≥ 90, amber 80–89, red < 80. */
@Component({
  selector: 'dt-score',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [Pill],
  template: `<dt-pill [label]="text()" [tone]="tone()" [attr.aria-label]="'Quality score ' + text()" />`,
})
export class ScorePill {
  readonly score = input<number | null | undefined>(null);
  protected readonly text = computed(() => scoreText(this.score()));
  protected readonly tone = computed(() => scoreTone(this.score()));
}
