import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { AppConfigService, DEFAULT_CONFIG, normaliseConfig } from './app-config';

describe('normaliseConfig', () => {
  it('fills defaults and trims the API base', () => {
    expect(normaliseConfig(null)).toEqual(DEFAULT_CONFIG);
    expect(normaliseConfig({ apiBase: 'https://apim.example/datatrust/' }).apiBase).toBe('https://apim.example/datatrust');
    expect(normaliseConfig({ authMode: 'something' as never }).authMode).toBe('dev');
    expect(normaliseConfig({ authMode: 'entra', entraClientId: 'c' }).authMode).toBe('entra');
  });
});

describe('AppConfigService', () => {
  beforeEach(() => TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] }));

  it('loads assets/config.json and builds API URLs', async () => {
    const svc = TestBed.inject(AppConfigService);
    const p = svc.load();
    TestBed.inject(HttpTestingController)
      .expectOne('assets/config.json')
      .flush({ authMode: 'entra', entraClientId: 'cid', entraTenantId: 'tid', apiScope: 'api://dt/access_as_user', apiBase: '/api' });
    const cfg = await p;
    expect(cfg.authMode).toBe('entra');
    expect(svc.api('/search')).toBe('/api/v1/search');
    expect(svc.api('me')).toBe('/api/v1/me');
  });

  it('falls back to dev defaults when the file is missing', async () => {
    const svc = TestBed.inject(AppConfigService);
    const p = svc.load();
    TestBed.inject(HttpTestingController).expectOne('assets/config.json').flush('', { status: 404, statusText: 'Not Found' });
    expect(await p).toEqual(DEFAULT_CONFIG);
  });
});
