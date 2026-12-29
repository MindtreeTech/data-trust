import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { AuthService } from './auth.service';

const STEWARD = { id: 'p-steward', name: 'S. Steward · Data Office', roles: ['DataSteward', 'DataOfficeLead', 'DataConsumer'], domains: ['*'] };
const CONSUMER = { id: 'p-consumer', name: 'L. Analyst', roles: ['DataConsumer'], domains: ['*'] };

describe('AuthService (dev mode)', () => {
  let auth: AuthService;
  let ctrl: HttpTestingController;

  beforeEach(() => {
    sessionStorage.clear();
    TestBed.configureTestingModule({ providers: [provideRouter([]), provideHttpClient(), provideHttpClientTesting()] });
    auth = TestBed.inject(AuthService);
    ctrl = TestBed.inject(HttpTestingController);
  });

  afterEach(() => ctrl.verify());

  it('lists personas without the pipeline service account', async () => {
    const p = auth.devPersonas();
    ctrl.expectOne('/api/v1/auth/dev-personas').flush([
      { persona: 'steward', name: 'S. Steward · Data Office', roles: ['DataSteward'], domains: ['*'] },
      { persona: 'pipeline', name: 'quality-engine', roles: ['Pipeline'], domains: ['*'] },
    ]);
    expect((await p).map((x) => x.persona)).toEqual(['steward']);
  });

  it('signs in with a dev token, stores it and loads /me', async () => {
    const p = auth.devLogin('steward');
    const tokenReq = ctrl.expectOne('/api/v1/auth/dev-token');
    expect(tokenReq.request.body).toEqual({ persona: 'steward' });
    tokenReq.flush({ token: 'jwt-abc', expiresAt: new Date(Date.now() + 3600_000).toISOString() });
    (await vi.waitFor(() => ctrl.expectOne('/api/v1/me'))).flush(STEWARD);
    await p;
    expect(auth.isAuthenticated()).toBe(true);
    expect(await auth.accessToken()).toBe('jwt-abc');
    expect(JSON.parse(sessionStorage.getItem('dt.devToken')!).persona).toBe('steward');
    expect(auth.canSee('admin')).toBe(true);
    expect(auth.canDecide()).toBe(true);
    expect(auth.navItems().map((n) => n.label)).toEqual(['Catalogue', 'Quality', 'Lineage', 'Issues', 'Approvals', 'Admin']);
  });

  it('hides Admin and decisions from consumers', async () => {
    const p = auth.devLogin('consumer');
    ctrl.expectOne('/api/v1/auth/dev-token').flush({ token: 't', expiresAt: new Date(Date.now() + 3600_000).toISOString() });
    (await vi.waitFor(() => ctrl.expectOne('/api/v1/me'))).flush(CONSUMER);
    await p;
    expect(auth.canSee('admin')).toBe(false);
    expect(auth.canDecide()).toBe(false);
    expect(auth.canWorkIssues()).toBe(false);
    expect(auth.homePath()).toBe('/catalogue');
  });

  it('drops an expired token', async () => {
    const p = auth.devLogin('steward');
    ctrl.expectOne('/api/v1/auth/dev-token').flush({ token: 'old', expiresAt: new Date(Date.now() - 1000).toISOString() });
    (await vi.waitFor(() => ctrl.expectOne('/api/v1/me'))).flush(STEWARD);
    await p;
    expect(await auth.accessToken()).toBeNull();
    expect(sessionStorage.getItem('dt.devToken')).toBeNull();
  });
});
