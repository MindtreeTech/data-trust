import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { SearchResult } from '../../core/api/api.models';
import { CataloguePage } from './catalogue.page';

const RESULT: SearchResult = {
  total: 24,
  items: [
    {
      id: 'ds-1', qualifiedName: 'gold.fact_vendor_spend', name: 'fact_vendor_spend', description: 'Spend by invoice line',
      domain: 'FIN', domainName: 'Finance', owner: 'Finance Data', source: 'Databricks', layer: 'gold', qualityScore: 98,
      certification: 'CERTIFIED', freshnessHours: 2, lastLoadAt: '2026-12-28T08:00:00Z',
    },
    {
      id: 'ds-5', qualifiedName: 'bronze.vendor_files', name: 'vendor_files', description: 'Raw vendor uploads',
      domain: 'PROC', domainName: 'Procurement', owner: 'Data Engineering', source: 'ADLS', layer: 'bronze', qualityScore: 67,
      certification: 'NOT_CERTIFIED', freshnessHours: 4, lastLoadAt: '2026-12-28T06:00:00Z',
    },
  ],
  facets: {
    domain: [{ value: 'FIN', label: 'Finance', count: 412 }, { value: 'PROC', label: 'Procurement', count: 286 }],
    certification: [{ value: 'CERTIFIED', label: 'Certified', count: 318 }, { value: 'IN_REVIEW', label: 'In review', count: 74 }],
    source: [{ value: 'Snowflake', count: 620 }, { value: 'ADLS', count: 215 }],
  },
  terms: [{ id: 't-spend', term: 'Vendor spend', definition: 'Amount paid to a vendor.' }],
  owners: [],
};

describe('CataloguePage', () => {
  let ctrl: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideRouter([]), provideHttpClient(), provideHttpClientTesting()] });
    ctrl = TestBed.inject(HttpTestingController);
  });

  async function render(inputs: Record<string, string> = {}) {
    const f = TestBed.createComponent(CataloguePage);
    for (const [k, v] of Object.entries(inputs)) f.componentRef.setInput(k, v);
    TestBed.tick();
    const req = ctrl.expectOne((r) => r.url === '/api/v1/search');
    return { f, req };
  }

  it('searches with the query and filters from the URL', async () => {
    const { req } = await render({ q: 'vendor spend', certification: 'CERTIFIED' });
    expect(req.request.params.get('q')).toBe('vendor spend');
    expect(req.request.params.get('certification')).toBe('CERTIFIED');
    expect(req.request.params.get('domain')).toBeNull();
    expect(req.request.params.get('page')).toBe('0');
    expect(req.request.params.get('size')).toBe('25');
    req.flush(RESULT);
  });

  it('shows the result count, facet counts and matching glossary terms', async () => {
    const { f, req } = await render({ q: 'vendor spend' });
    req.flush(RESULT);
    await f.whenStable();
    const el = f.nativeElement as HTMLElement;
    expect(el.querySelector('#results-title')!.textContent).toContain('Search results for "vendor spend" (24)');
    const facetText = el.querySelector('aside')!.textContent!;
    expect(facetText).toContain('Finance');
    expect(facetText).toContain('412');
    expect(facetText).toContain('Certified');
    expect(facetText).toContain('318');
    expect(facetText).toContain('Snowflake');
    expect(el.textContent).toContain('Vendor spend');
  });

  it('toggles a facet through the URL', async () => {
    const { f, req } = await render({ q: 'vendor' });
    req.flush(RESULT);
    await f.whenStable();
    const nav = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    const button = [...(f.nativeElement as HTMLElement).querySelectorAll<HTMLButtonElement>('.dt-facet__item')].find((b) =>
      b.textContent!.includes('Procurement'),
    )!;
    expect(button.getAttribute('aria-pressed')).toBe('false');
    button.click();
    expect(nav).toHaveBeenCalledWith([], { queryParams: { domain: 'PROC', page: null }, queryParamsHandling: 'merge' });
  });

  it('marks the selected facet as pressed', async () => {
    const { f, req } = await render({ domain: 'FIN' });
    req.flush(RESULT);
    await f.whenStable();
    const pressed = (f.nativeElement as HTMLElement).querySelector('.dt-facet__item[aria-pressed="true"]');
    expect(pressed?.textContent).toContain('Finance');
  });

  it('shows an empty state when nothing matches', async () => {
    const { f, req } = await render({ q: 'nothing' });
    req.flush({ ...RESULT, total: 0, items: [] });
    await f.whenStable();
    expect((f.nativeElement as HTMLElement).textContent).toContain('No datasets match');
  });
});
