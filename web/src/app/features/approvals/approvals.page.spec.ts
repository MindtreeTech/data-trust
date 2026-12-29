import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Approval, ApprovalDetail, Me } from '../../core/api/api.models';
import { AuthService } from '../../core/auth/auth.service';
import { detailRows, SELF_APPROVAL_MESSAGE } from './approval-panel';
import { ApprovalsPage } from './approvals.page';

const LIST: Approval[] = [
  { id: 'AR-2003', type: 'SCHEMA_CHANGE', summary: 'remove column', dataset: 'gold.fact_contract_sla', datasetId: 'ds-7', requestedBy: 'Data Engineering', requestedById: 'p-engineer', requestedAt: '2026-12-28T08:00:00Z', age: '4 h', risk: 'HIGH', status: 'PENDING' },
  { id: 'AR-2001', type: 'ACCESS', summary: 'analyst role', dataset: 'gold.dim_vendor', datasetId: 'ds-2', requestedBy: 'L. Analyst', requestedById: 'p-consumer', requestedAt: '2026-12-26T08:00:00Z', age: '2 days', risk: 'LOW', status: 'PENDING' },
];
const SCHEMA: ApprovalDetail = {
  ...LIST[0],
  detail: { change: 'Remove sla_band' },
  impact: { downstreamAssets: 6, ownersNotified: '4 of 6', tests: 'Passed', plannedRelease: '2026-11-18', rollback: 'Restore Delta version' },
  checks: [],
  history: [],
};
const CERT: ApprovalDetail = {
  id: 'AR-2002', type: 'CERTIFICATION', summary: 'Certification', dataset: 'silver.sap_invoice_line', datasetId: 'ds-3', requestedBy: 'Data Engineering',
  requestedById: 'p-engineer', requestedAt: '2026-12-27T08:00:00Z', age: '1 day', risk: 'MEDIUM', status: 'PENDING', detail: {}, impact: null,
  checks: [{ name: 'Named owner', ok: true }, { name: 'No open critical issues', ok: false }],
};

/** Lets httpResource deliver a flushed response, then runs change detection. */
async function settle() {
  await new Promise((r) => setTimeout(r));
  TestBed.tick();
}

const person = (id: string, roles: Me['roles']): Me => ({ id, name: id, roles, domains: ['*'] });

describe('detailRows', () => {
  it('lists schema change impact as in the mock-up', () => {
    const rows = detailRows(SCHEMA);
    const get = (l: string) => rows.find((r) => r.label === l)?.value;
    expect(get('Change')).toBe('Remove sla_band');
    expect(get('Downstream assets')).toBe('6');
    expect(get('Owners notified')).toBe('4 of 6');
    expect(get('Tests')).toBe('Passed');
    expect(get('Planned release')).toBe('18 Nov');
    expect(get('Rollback')).toBe('Restore Delta version');
  });
});

describe('ApprovalsPage', () => {
  let ctrl: HttpTestingController;
  const me = signal<Me | null>(null);
  const canDecide = signal(true);

  function setup(user: Me, decider: boolean) {
    me.set(user);
    canDecide.set(decider);
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: AuthService, useValue: { me, canDecide } },
      ],
    });
    ctrl = TestBed.inject(HttpTestingController);
  }

  async function render(id?: string) {
    const f = TestBed.createComponent(ApprovalsPage);
    if (id) f.componentRef.setInput('id', id);
    await settle();
    return f;
  }

  const el = (f: { nativeElement: unknown }) => f.nativeElement as HTMLElement;
  const button = (f: { nativeElement: unknown }, name: string) =>
    [...el(f).querySelectorAll<HTMLButtonElement>('button')].find((b) => b.textContent!.trim() === name);

  it('shows the decision queue and the first request in detail', async () => {
    setup(person('p-steward', ['DataSteward', 'DataConsumer']), true);
    const f = await render();
    const list = ctrl.expectOne((r) => r.url === '/api/v1/approvals');
    expect(list.request.params.get('status')).toBe('PENDING');
    expect(list.request.params.get('mine')).toBe('true');
    list.flush(LIST);
    await settle();
    expect(el(f).textContent).toContain('Waiting for your decision');
    expect(el(f).querySelectorAll('tbody tr')).toHaveLength(2);
    ctrl.expectOne('/api/v1/approvals/AR-2003').flush(SCHEMA);
    await f.whenStable();
    expect(el(f).textContent).toContain('Schema change details');
    expect(el(f).textContent).toContain('Restore Delta version');
    expect(el(f).textContent).toContain(SELF_APPROVAL_MESSAGE);
    expect(button(f, 'Approve')!.disabled).toBe(false);
    expect(button(f, 'Reject')).toBeTruthy();
    expect(button(f, 'Ask for details')).toBeTruthy();
  });

  it('does not let the requester decide their own change', async () => {
    setup(person('p-engineer', ['DataSteward', 'DataEngineer']), true);
    const f = await render('AR-2003');
    ctrl.expectOne((r) => r.url === '/api/v1/approvals').flush(LIST);
    await settle();
    ctrl.expectOne('/api/v1/approvals/AR-2003').flush(SCHEMA);
    await f.whenStable();
    expect(button(f, 'Approve')!.disabled).toBe(true);
    expect(button(f, 'Reject')!.disabled).toBe(true);
    expect(el(f).querySelector('.dt-self-note--active')!.textContent).toBe(SELF_APPROVAL_MESSAGE);
  });

  it('needs a reason to reject, then posts the decision', async () => {
    setup(person('p-steward', ['DataSteward']), true);
    const f = await render('AR-2003');
    ctrl.expectOne((r) => r.url === '/api/v1/approvals').flush(LIST);
    await settle();
    ctrl.expectOne('/api/v1/approvals/AR-2003').flush(SCHEMA);
    await f.whenStable();

    button(f, 'Reject')!.click();
    await f.whenStable();
    expect(el(f).querySelector('[role="alert"]')!.textContent).toContain('Give a reason');
    ctrl.expectNone('/api/v1/approvals/AR-2003/decision');

    const reason = el(f).querySelector<HTMLTextAreaElement>('textarea[name="reason"]')!;
    reason.value = 'Two report owners have not confirmed';
    reason.dispatchEvent(new Event('input'));
    await f.whenStable();
    button(f, 'Reject')!.click();
    const req = ctrl.expectOne('/api/v1/approvals/AR-2003/decision');
    expect(req.request.body).toEqual({ decision: 'REJECT', reason: 'Two report owners have not confirmed' });
    req.flush({ ...SCHEMA, status: 'REJECTED' });
  });

  it('shows the certification checklist', async () => {
    setup(person('p-steward', ['DataSteward']), true);
    const f = await render('AR-2002');
    ctrl.expectOne((r) => r.url === '/api/v1/approvals').flush([...LIST, CERT]);
    await settle();
    ctrl.expectOne('/api/v1/approvals/AR-2002').flush(CERT);
    await f.whenStable();
    expect(el(f).textContent).toContain('Certification checklist');
    expect(el(f).querySelectorAll('.dt-checks li')).toHaveLength(2);
    expect(el(f).querySelector('.dt-check--fail')!.textContent).toContain('No open critical issues');
  });

  it('shows all visible requests without decision buttons to consumers', async () => {
    setup(person('p-consumer', ['DataConsumer']), false);
    const f = await render();
    const list = ctrl.expectOne((r) => r.url === '/api/v1/approvals');
    expect(list.request.params.get('status')).toBe('all');
    expect(list.request.params.has('mine')).toBe(false);
    list.flush([LIST[1]]);
    await settle();
    ctrl.expectOne('/api/v1/approvals/AR-2001').flush({ ...LIST[1], detail: { role: 'analyst' }, checks: [] });
    await f.whenStable();
    expect(el(f).textContent).toContain('All requests');
    expect(button(f, 'Approve')).toBeUndefined();
  });
});
