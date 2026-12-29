import { HttpBackend, HttpClient } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';

/** Runtime configuration, written by the nginx container at start (`assets/config.json`, CONTRACT.md section 9). */
export interface AppConfig {
  authMode: 'dev' | 'entra';
  entraClientId: string;
  entraTenantId: string;
  /** e.g. api://datatrust-dev/access_as_user */
  apiScope: string;
  /** Prefix for the REST API, default `/api` (calls go to `${apiBase}/v1/...`). */
  apiBase: string;
}

export const DEFAULT_CONFIG: AppConfig = {
  authMode: 'dev',
  entraClientId: '',
  entraTenantId: '',
  apiScope: '',
  apiBase: '/api',
};

/** Normalises a partially filled or malformed config file. */
export function normaliseConfig(raw: Partial<AppConfig> | null | undefined): AppConfig {
  const c = { ...DEFAULT_CONFIG, ...(raw ?? {}) };
  const authMode = c.authMode === 'entra' ? 'entra' : 'dev';
  const apiBase = (c.apiBase || '/api').replace(/\/+$/, '');
  return {
    authMode,
    entraClientId: c.entraClientId ?? '',
    entraTenantId: c.entraTenantId ?? '',
    apiScope: c.apiScope ?? '',
    apiBase,
  };
}

@Injectable({ providedIn: 'root' })
export class AppConfigService {
  // HttpBackend bypasses interceptors: the config is needed before the auth interceptor can work.
  private readonly http = new HttpClient(inject(HttpBackend));
  private readonly _config = signal<AppConfig>(DEFAULT_CONFIG);

  readonly config = this._config.asReadonly();
  readonly apiBase = computed(() => this._config().apiBase);

  async load(): Promise<AppConfig> {
    try {
      const raw = await firstValueFrom(this.http.get<Partial<AppConfig>>('assets/config.json'));
      this._config.set(normaliseConfig(raw));
    } catch {
      // Missing file (e.g. plain `ng serve` without assets) → local defaults.
      this._config.set(DEFAULT_CONFIG);
    }
    return this._config();
  }

  /** Test helper and runtime override. */
  set(config: Partial<AppConfig>): void {
    this._config.set(normaliseConfig(config));
  }

  /** Absolute API URL for a `/v1` path, e.g. `api('/search')` → `/api/v1/search`. */
  api(path: string): string {
    return `${this._config().apiBase}/v1${path.startsWith('/') ? path : `/${path}`}`;
  }
}
