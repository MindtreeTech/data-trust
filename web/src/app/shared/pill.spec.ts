import { TestBed } from '@angular/core/testing';
import { Pill, ScorePill } from './pill';

describe('Pill', () => {
  it('shows the humanised status with its tone', async () => {
    const f = TestBed.createComponent(Pill);
    f.componentRef.setInput('status', 'IN_REVIEW');
    await f.whenStable();
    const el = f.nativeElement as HTMLElement;
    expect(el.textContent?.trim()).toBe('In review');
    expect(el.className).toContain('dt-pill--warn');
  });

  it('accepts label and tone overrides', async () => {
    const f = TestBed.createComponent(Pill);
    f.componentRef.setInput('label', 'Passed');
    f.componentRef.setInput('tone', 'good');
    await f.whenStable();
    expect((f.nativeElement as HTMLElement).className).toContain('dt-pill--good');
  });
});

describe('ScorePill', () => {
  it.each([
    [98, '98', 'good'],
    [89, '89', 'warn'],
    [67, '67', 'bad'],
  ])('score %s shows %s in %s', async (score, text, tone) => {
    const f = TestBed.createComponent(ScorePill);
    f.componentRef.setInput('score', score);
    await f.whenStable();
    const pill = (f.nativeElement as HTMLElement).querySelector('dt-pill')!;
    expect(pill.textContent?.trim()).toBe(text);
    expect(pill.className).toContain(`dt-pill--${tone}`);
  });
});
