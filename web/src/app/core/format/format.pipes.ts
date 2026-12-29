import { Pipe, PipeTransform } from '@angular/core';
import * as f from './format';

@Pipe({ name: 'dtFreshness' })
export class FreshnessPipe implements PipeTransform {
  transform(hours: number | null | undefined): string {
    return f.freshnessText(hours);
  }
}

@Pipe({ name: 'dtRelative' })
export class RelativeTimePipe implements PipeTransform {
  transform(iso: string | null | undefined): string {
    return f.relativeTime(iso);
  }
}

@Pipe({ name: 'dtScoreTone' })
export class ScoreTonePipe implements PipeTransform {
  transform(score: number | null | undefined): f.Tone {
    return f.scoreTone(score);
  }
}

@Pipe({ name: 'dtSlaTone' })
export class SlaTonePipe implements PipeTransform {
  transform(state: string | null | undefined): f.Tone {
    return f.slaTone(state);
  }
}

@Pipe({ name: 'dtHumanise' })
export class HumanisePipe implements PipeTransform {
  transform(code: string | null | undefined): string {
    return f.humanise(code);
  }
}

@Pipe({ name: 'dtDate' })
export class ShortDatePipe implements PipeTransform {
  transform(iso: string | null | undefined, withYear = false): string {
    return f.shortDate(iso, withYear);
  }
}

@Pipe({ name: 'dtDateTime' })
export class DateTimePipe implements PipeTransform {
  transform(iso: string | null | undefined): string {
    return f.dateTime(iso);
  }
}

@Pipe({ name: 'dtNumber' })
export class NumberPipe implements PipeTransform {
  transform(v: number | null | undefined, mode: 'integer' | 'compact' | 'percent' = 'integer'): string {
    if (mode === 'compact') return f.compactNumber(v);
    if (mode === 'percent') return f.percent(v);
    return f.integer(v);
  }
}

export const FORMAT_PIPES = [
  FreshnessPipe,
  RelativeTimePipe,
  ScoreTonePipe,
  SlaTonePipe,
  HumanisePipe,
  ShortDatePipe,
  DateTimePipe,
  NumberPipe,
] as const;
