import {
  compactNumber,
  freshnessText,
  humanise,
  relativeTime,
  riskTone,
  scoreText,
  scoreTone,
  shortDatasetName,
  shortDate,
  slaTone,
  toneFor,
} from './format';
import { FreshnessPipe, ScoreTonePipe, SlaTonePipe } from './format.pipes';

describe('freshnessText', () => {
  it('formats hours and days as in the catalogue mock-up', () => {
    expect(freshnessText(2)).toBe('2 h');
    expect(freshnessText(6.7)).toBe('6 h');
    expect(freshnessText(24)).toBe('1 day');
    expect(freshnessText(26)).toBe('1 day');
    expect(freshnessText(72)).toBe('3 days');
  });

  it('handles recent and missing values', () => {
    expect(freshnessText(0.4)).toBe('< 1 h');
    expect(freshnessText(null)).toBe('—');
    expect(freshnessText(undefined)).toBe('—');
    expect(freshnessText(-1)).toBe('—');
  });

  it('is exposed as a pipe', () => {
    expect(new FreshnessPipe().transform(4)).toBe('4 h');
  });
});

describe('scoreTone', () => {
  it('is green from 90, amber 80–89 and red below 80', () => {
    expect(scoreTone(98)).toBe('good');
    expect(scoreTone(90)).toBe('good');
    expect(scoreTone(89)).toBe('warn');
    expect(scoreTone(80)).toBe('warn');
    expect(scoreTone(79)).toBe('bad');
    expect(scoreTone(67)).toBe('bad');
  });

  it('uses the rounded integer that the UI shows', () => {
    expect(scoreTone(89.6)).toBe('good');
    expect(scoreTone(79.5)).toBe('warn');
    expect(scoreText(89.6)).toBe('90');
  });

  it('is neutral without a score', () => {
    expect(scoreTone(null)).toBe('neutral');
    expect(scoreText(null)).toBe('—');
    expect(new ScoreTonePipe().transform(82)).toBe('warn');
  });
});

describe('slaTone', () => {
  it('maps the API slaState', () => {
    expect(slaTone('PAST')).toBe('bad');
    expect(slaTone('DUE')).toBe('warn');
    expect(slaTone('OK')).toBe('neutral');
    expect(new SlaTonePipe().transform('PAST')).toBe('bad');
  });
});

describe('status tones', () => {
  it('matches the pill colours in the mock-ups', () => {
    expect(toneFor('CERTIFIED')).toBe('good');
    expect(toneFor('IN_REVIEW')).toBe('warn');
    expect(toneFor('NOT_CERTIFIED')).toBe('neutral');
    expect(toneFor('SUSPENDED')).toBe('bad');
    expect(toneFor('CRITICAL')).toBe('bad');
    expect(toneFor('MEDIUM')).toBe('warn');
    expect(toneFor('LOW')).toBe('neutral');
    expect(toneFor('FIX_IN_TEST')).toBe('teal');
    expect(toneFor('Passed')).toBe('good');
    expect(riskTone('LOW')).toBe('good');
    expect(riskTone('HIGH')).toBe('bad');
  });
});

describe('text helpers', () => {
  it('humanises enum codes', () => {
    expect(humanise('IN_REVIEW')).toBe('In review');
    expect(humanise('WAITING_ON_SOURCE')).toBe('Waiting on source');
    expect(humanise(null)).toBe('—');
  });

  it('strips the layer from dataset names', () => {
    expect(shortDatasetName('gold.fact_vendor_spend')).toBe('fact_vendor_spend');
    expect(shortDatasetName('plain')).toBe('plain');
  });

  it('formats compact numbers, dates and relative times', () => {
    expect(compactNumber(18_400_000)).toBe('18.4M');
    expect(compactNumber(4_800)).toBe('4.8K');
    expect(compactNumber(950)).toBe('950');
    expect(shortDate('2026-10-21T03:10:00Z')).toBe('21 Oct');
    const now = new Date('2026-12-28T12:00:00Z');
    expect(relativeTime('2026-12-28T10:00:00Z', now)).toBe('2 h ago');
    expect(relativeTime('2026-12-28T11:30:00Z', now)).toBe('30 min ago');
    expect(relativeTime('2026-12-25T12:00:00Z', now)).toBe('3 days ago');
  });
});
