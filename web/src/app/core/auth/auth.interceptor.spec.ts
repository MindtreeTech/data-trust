import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom } from 'rxjs';
import { AppConfigService } from '../config/app-config';
import { authInterceptor } from './auth.interceptor';
import { AuthService } from './auth.service';

describe('authInterceptor', () => {
  let http: HttpClient;
  let ctrl: HttpTestingController;
  const auth = { accessToken: vi.fn(async () => 'tok-123'), sessionExpired: vi.fn() };

  beforeEach(() => {
    auth.sessionExpired.mockClear();
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([authInterceptor])),
        provideHttpClientTesting(),
        { provide: AuthService, useValue: auth },
      ],
    });
    http = TestBed.inject(HttpClient);
    ctrl = TestBed.inject(HttpTestingController);
  });

  afterEach(() => ctrl.verify());

  it('adds the bearer token to API calls', async () => {
    const p = firstValueFrom(http.get('/api/v1/search'));
    await Promise.resolve();
    const req = ctrl.expectOne('/api/v1/search');
    expect(req.request.headers.get('Authorization')).toBe('Bearer tok-123');
    req.flush({});
    await p;
  });

  it('uses the configured apiBase (e.g. API Management)', async () => {
    TestBed.inject(AppConfigService).set({ apiBase: 'https://apim.example/dt' });
    const p = firstValueFrom(http.get('https://apim.example/dt/v1/me'));
    await Promise.resolve();
    const req = ctrl.expectOne('https://apim.example/dt/v1/me');
    expect(req.request.headers.get('Authorization')).toBe('Bearer tok-123');
    req.flush({});
    await p;
  });

  it('does not add a token to dev sign-in endpoints or other hosts', () => {
    void firstValueFrom(http.get('/api/v1/auth/dev-personas'));
    const a = ctrl.expectOne('/api/v1/auth/dev-personas');
    expect(a.request.headers.has('Authorization')).toBe(false);
    a.flush([]);
    void firstValueFrom(http.get('assets/config.json'));
    const b = ctrl.expectOne('assets/config.json');
    expect(b.request.headers.has('Authorization')).toBe(false);
    b.flush({});
  });

  it('ends the session on 401', async () => {
    const p = firstValueFrom(http.get('/api/v1/issues'));
    await Promise.resolve();
    ctrl.expectOne('/api/v1/issues').flush({ title: 'Unauthorized' }, { status: 401, statusText: 'Unauthorized' });
    await expect(p).rejects.toBeTruthy();
    expect(auth.sessionExpired).toHaveBeenCalled();
  });
});
