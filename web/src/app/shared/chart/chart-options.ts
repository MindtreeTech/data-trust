import type { EChartsCoreOption } from 'echarts/core';
import { DimensionScore, TrendPoint } from '../../core/api/api.models';
import { humanise, monthLabel, scoreText, shortDate } from '../../core/format/format';

export const CHART_COLORS = {
  score: '#5552d6',
  target: '#3b4252',
  axis: '#6b7180',
  grid: '#eef0f4',
  track: '#e9ebf0',
};

/** Score trend: score line + dashed target line on a 0–100 axis (quality scorecard mock-up). */
export function trendChart(points: TrendPoint[], opts: { yMin?: number } = {}): EChartsCoreOption {
  const dates = points.map((p) => p.date);
  let lastMonth = '';
  return {
    aria: { enabled: true, decal: { show: false } },
    animation: false,
    grid: { left: 8, right: 12, top: 12, bottom: 36, containLabel: true },
    tooltip: {
      trigger: 'axis',
      valueFormatter: (v: unknown) => (typeof v === 'number' ? scoreText(v) : '—'),
    },
    legend: { bottom: 0, left: 0, icon: 'rect', itemWidth: 10, itemHeight: 10, textStyle: { color: '#474d5e' } },
    xAxis: {
      type: 'category',
      data: dates,
      boundaryGap: false,
      axisLine: { lineStyle: { color: CHART_COLORS.grid } },
      axisTick: { show: false },
      axisLabel: {
        color: CHART_COLORS.axis,
        fontSize: 11,
        // One label per month, as in the mock-up.
        interval: (_i: number, value: string) => {
          const m = monthLabel(value);
          if (m === lastMonth) return false;
          lastMonth = m;
          return true;
        },
        formatter: (value: string) => monthLabel(value),
      },
    },
    yAxis: {
      type: 'value',
      min: opts.yMin ?? 0,
      max: 100,
      splitNumber: 4,
      axisLabel: { color: CHART_COLORS.axis, fontSize: 11 },
      splitLine: { lineStyle: { color: CHART_COLORS.grid } },
    },
    series: [
      {
        name: 'Score',
        type: 'line',
        data: points.map((p) => p.score),
        showSymbol: false,
        connectNulls: true,
        itemStyle: { color: CHART_COLORS.score },
        lineStyle: { color: CHART_COLORS.score, width: 2 },
      },
      {
        name: 'Target',
        type: 'line',
        data: points.map((p) => p.target),
        showSymbol: false,
        itemStyle: { color: CHART_COLORS.target },
        lineStyle: { color: CHART_COLORS.target, width: 1.5, type: 'dashed' },
      },
    ],
  };
}

/** Horizontal bars per quality dimension (0–100). */
export function dimensionChart(dims: DimensionScore[]): EChartsCoreOption {
  const rows = [...dims].reverse();
  return {
    aria: { enabled: true },
    animation: false,
    grid: { left: 8, right: 36, top: 4, bottom: 4, containLabel: true },
    tooltip: { trigger: 'axis', axisPointer: { type: 'none' }, valueFormatter: (v: unknown) => (typeof v === 'number' ? scoreText(v) : '—') },
    xAxis: { type: 'value', min: 0, max: 100, show: false },
    yAxis: {
      type: 'category',
      data: rows.map((d) => humanise(d.dimension)),
      axisLine: { show: false },
      axisTick: { show: false },
      axisLabel: { color: '#1f2333', fontSize: 13 },
    },
    series: [
      {
        name: 'Score',
        type: 'bar',
        data: rows.map((d) => d.score),
        barWidth: 10,
        showBackground: true,
        backgroundStyle: { color: CHART_COLORS.track, borderRadius: 5 },
        itemStyle: { color: CHART_COLORS.score, borderRadius: 5 },
        label: {
          show: true,
          position: 'right',
          fontWeight: 700,
          color: '#1f2333',
          formatter: (p: { value: number | null }) => scoreText(p.value),
        },
      },
    ],
  };
}

/** Rows for the accessible data-table alternative to the trend chart (weekly samples). */
export function trendTableRows(points: TrendPoint[], every = 7): { date: string; score: string; target: string }[] {
  const out: { date: string; score: string; target: string }[] = [];
  for (let i = points.length - 1; i >= 0; i -= every) {
    const p = points[i];
    out.push({ date: shortDate(p.date, true), score: scoreText(p.score), target: scoreText(p.target) });
  }
  return out;
}
