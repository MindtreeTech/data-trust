import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import { FacetValue } from '../../core/api/api.models';
import { Tone, humanise, integer, toneFor } from '../../core/format/format';

/** One facet group (Domain, Certification, Source): toggle buttons with counts from the API. */
@Component({
  selector: 'dt-facet-list',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h3 class="dt-facet__title" [id]="headingId()">{{ heading() }}</h3>
    <ul class="dt-facet__list" role="list" [attr.aria-labelledby]="headingId()">
      @for (f of values(); track f.value) {
        <li>
          <button
            type="button"
            class="dt-facet__item"
            [class.dt-facet__item--on]="f.value === selected()"
            [attr.aria-pressed]="f.value === selected()"
            (click)="toggle.emit(f.value === selected() ? null : f.value)"
          >
            <span class="dt-facet__label">{{ label(f) }}</span>
            <span class="dt-facet__count" [class]="'dt-facet__count dt-facet__count--' + tone(f)">{{ count(f) }}</span>
          </button>
        </li>
      } @empty {
        <li class="dt-muted">None</li>
      }
    </ul>
  `,
  styles: `
    :host { display: block; margin-bottom: 10px; }
    .dt-facet__title { font-size: 14px; font-weight: 700; margin: 8px 0 4px; }
    .dt-facet__list { list-style: none; margin: 0; padding: 0; }
    .dt-facet__item { width: 100%; display: flex; justify-content: space-between; align-items: center; gap: 8px; padding: 3px 4px; border: none; background: none; border-radius: 4px; font: inherit; font-size: 13px; color: var(--dt-text); cursor: pointer; min-height: 26px; text-align: left; }
    .dt-facet__item:hover { background: #f3f4f8; }
    .dt-facet__item--on { background: var(--dt-brand-soft); font-weight: 600; }
    .dt-facet__count { font-size: 12px; font-weight: 600; padding: 0 8px; border-radius: 999px; line-height: 18px; background: var(--dt-neutral-bg); color: var(--dt-neutral); }
    .dt-facet__count--good { background: var(--dt-good-bg); color: var(--dt-good); }
    .dt-facet__count--warn { background: var(--dt-warn-bg); color: var(--dt-warn); }
    .dt-facet__count--bad { background: var(--dt-bad-bg); color: var(--dt-bad); }
  `,
})
export class FacetList {
  readonly heading = input.required<string>();
  readonly facetKey = input.required<string>();
  readonly values = input<FacetValue[]>([]);
  readonly selected = input<string | null>(null);
  /** Colour the counts by status (certification facet). */
  readonly toned = input(false);
  readonly toggle = output<string | null>();

  protected headingId(): string {
    return `facet-${this.facetKey()}`;
  }

  protected label(f: FacetValue): string {
    return f.label ?? (this.toned() ? humanise(f.value) : f.value);
  }

  protected count(f: FacetValue): string {
    return integer(f.count);
  }

  protected tone(f: FacetValue): Tone {
    if (!this.toned()) return 'neutral';
    const t = toneFor(f.value);
    return t === 'info' || t === 'teal' ? 'neutral' : t;
  }
}
