import { HttpErrorResponse, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { ApiService, errorMessage } from './api.service';

describe('errorMessage', () => {
  it('uses RFC 9457 problem detail and extra errors', () => {
    const e = new HttpErrorResponse({
      status: 422,
      error: { title: 'Unprocessable', status: 422, detail: 'Certification rules are not met.', errors: ['No open critical issues'] },
    });
    expect(errorMessage(e)).toBe('Certification rules are not met. No open critical issues');
  });

  it('reads problem JSON delivered as text', () => {
    const e = new HttpErrorResponse({ status: 403, error: '{"detail":"The requester cannot approve their own change."}' });
    expect(errorMessage(e)).toBe('The requester cannot approve their own change.');
  });

  it('explains network and permission failures', () => {
    expect(errorMessage(new HttpErrorResponse({ status: 0 }))).toBe('Cannot reach the DataTrust API.');
    expect(errorMessage(new HttpErrorResponse({ status: 403 }))).toBe('You do not have permission to do this.');
    expect(errorMessage(new HttpErrorResponse({ status: 500 }))).toBe('Request failed (HTTP 500).');
  });
});

describe('ApiService', () => {
  beforeEach(() => TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] }));

  it('posts approval decisions with a reason', async () => {
    const api = TestBed.inject(ApiService);
    const p = api.decide('AR-2003', 'REJECT', 'Downstream owners not ready');
    const req = TestBed.inject(HttpTestingController).expectOne('/api/v1/approvals/AR-2003/decision');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ decision: 'REJECT', reason: 'Downstream owners not ready' });
    req.flush({ id: 'AR-2003', status: 'REJECTED' });
    expect((await p).status).toBe('REJECTED');
  });

  it('patches issues', async () => {
    const api = TestBed.inject(ApiService);
    const p = api.updateIssue('DQ-1042', { status: 'RESOLVED', rootCause: 'FX rate table late' });
    const req = TestBed.inject(HttpTestingController).expectOne('/api/v1/issues/DQ-1042');
    expect(req.request.method).toBe('PATCH');
    req.flush({ id: 'DQ-1042' });
    await p;
  });
});
