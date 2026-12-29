import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { NgxEchartsDirective } from 'ngx-echarts';
import { DimensionScore, TrendPoint } from '../../core/api/api.models';
import { humanise, scoreText } from '../../core/format/format';
import { dimensionChart, trendChart, trendTableRows } from './chart-options';

/** Score trend chart (score + dashed target) with a data-table alternative for screen-reader and keyboard users. */
@Component({
  selector: 'dt-score-trend',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [NgxEchartsDirective],
  template: `
    @if (points().length) {
      <div class="dt-chart" echarts [options]="options()" role="img" [attr.aria-label]="summary()"></div>
      <details class="dt-chart-data">
        <summary>Show trend as a table</summary>
        <div class="dt-table-scroll">
          <table class="dt-table">
            <thead><tr><th scope="col">Date</th><th scope="col" class="dt-num">Score</th><th scope="col" class="dt-num">Target</th></tr></thead>
            <tbody>
              @for (r of rows(); track r.date) {
                <tr><td>{{ r.date }}</td><td class="dt-num">{{ r.score }}</td><td class="dt-num">{{ r.target }}</td></tr>
              }
            </tbody>
          </table>
        </div>
      </details>
    } @else {
      <p class="dt-muted">No score history yet.</p>
    }
  `,
})
export class ScoreTrend {
  readonly points = input<TrendPoint[]>([]);
  protected readonly options = computed(() => trendChart(this.points()));
  protected readonly rows = computed(() => trendTableRows(this.points()));
  protected readonly summary = computed(() => {
    const p = this.points();
    if (!p.length) return 'No score history';
    const last = p[p.length - 1];
    return `Quality score trend over ${p.length} days. Latest score ${scoreText(last.score)}, target ${scoreText(last.target)}.`;
  });
}

/** Score by dimension as horizontal bars, with the values also available as a list. */
@Component({
  selector: 'dt-dimension-bars',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [NgxEchartsDirective],
  template: `
    @if (dimensions().length) {
      <div class="dt-dim-chart" echarts [options]="options()" role="img" [attr.aria-label]="summary()" [style.height.px]="dimensions().length * 40 + 8"></div>
    } @else {
      <p class="dt-muted">No checks have run yet.</p>
    }
  `,
  styles: `.dt-dim-chart { width: 100%; }`,
})
export class DimensionBars {
  readonly dimensions = input<DimensionScore[]>([]);
  protected readonly options = computed(() => dimensionChart(this.dimensions()));
  protected readonly summary = computed(
    () => 'Score by dimension: ' + this.dimensions().map((d) => `${humanise(d.dimension)} ${scoreText(d.score)}`).join(', '),
  );
}
