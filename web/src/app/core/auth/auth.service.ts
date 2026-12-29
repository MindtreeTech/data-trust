import { HttpClient } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { DevPersona, DevToken, Me, Role } from '../api/api.models';
import { AppConfigService } from '../config/app-config';
import { EntraClient } from './entra-client';

const TOKEN_KEY = 'dt.devToken';

export type NavKey = 'catalogue' | 'quality' | 'lineage' | 'issues' | 'approvals' | 'admin';

export interface NavItem {
  key: NavKey;
  label: string;
  path: string;
  /** Roles that see the item; empty = every signed-in portal user. */
  roles: Role[];
}

/** Navigation as in the mock-ups. The API enforces the same rules; this only hides what a role cannot use. */
export const NAV: NavItem[] = [
  { key: 'catalogue', label: 'Catalogue', path: '/catalogue', roles: [] },
  { key: 'quality', label: 'Quality', path: '/quality', roles: [] },
  { key: 'lineage', label: 'Lineage', path: '/lineage', roles: [] },
  { key: 'issues', label: 'Issues', path: '/issues', roles: [] },
  { key: 'approvals', label: 'Approvals', path: '/approvals', roles: [] },
  { key: 'admin', label: 'Admin', path: '/admin', roles: ['Admin', 'DataSteward'] },
];

/** Roles that may decide approvals (domain owner, steward for certification, admin). */
export const DECIDER_ROLES: Role[] = ['DataOwner', 'DataSteward', 'Admin'];
/** Roles that work issues (status, assignment, root cause). */
export const ISSUE_WORKER_ROLES: Role[] = ['DataOwner', 'DataSteward', 'DataEngineer', 'Admin'];

interface StoredToken {
  token: string;
  expiresAt: string;
  persona: string;
}

/**
 * Sign-in state. Dev mode: the backend issues an HS256 JWT for a seeded persona (CONTRACT.md section 4).
 * Entra mode: MSAL redirect sign-in; the interceptor adds a token for `apiScope`.
 */
@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly http = inject(HttpClient);
  private readonly router = inject(Router);
  private readonly cfg = inject(AppConfigService);

  private readonly _me = signal<Me | null>(null);
  private readonly _dev = signal<StoredToken | null>(readToken());
  private entra: EntraClient | null = null;

  readonly me = this._me.asReadonly();
  readonly isAuthenticated = computed(() => this._me() !== null);
  readonly mode = computed(() => this.cfg.config().authMode);
  readonly roles = computed<Role[]>(() => this._me()?.roles ?? []);
  readonly persona = computed(() => this._dev()?.persona ?? null);
  readonly navItems = computed(() => NAV.filter((n) => this.canSee(n.key)));
  readonly canDecide = computed(() => this.hasAnyRole(DECIDER_ROLES));
  readonly canWorkIssues = computed(() => this.hasAnyRole(ISSUE_WORKER_ROLES));
  readonly isAdmin = computed(() => this.hasAnyRole(['Admin']));
  /** Set when configuration or sign-in failed; shown on the login page. */
  readonly initError = signal<string | null>(null);

  /** Runs once at start-up (provideAppInitializer). Never throws: the login page shows errors. */
  async init(): Promise<void> {
    try {
      const config = await this.cfg.load();
      if (config.authMode === 'entra') {
        this.entra = await EntraClient.create(config);
        if (this.entra.signedIn) await this.loadMe();
      } else if (this._dev()) {
        await this.loadMe();
      }
    } catch (err) {
      this.initError.set(describe(err));
      this._me.set(null);
    }
  }

  /** Bearer token for API calls (null when signed out). */
  async accessToken(): Promise<string | null> {
    if (this.mode() === 'entra') return this.entra ? this.entra.accessToken() : null;
    const t = this._dev();
    if (!t) return null;
    if (t.expiresAt && Date.parse(t.expiresAt) <= Date.now()) {
      this.setDevToken(null);
      return null;
    }
    return t.token;
  }

  /** Seeded personas (dev mode only). The pipeline service persona is not a portal user. */
  async devPersonas(): Promise<DevPersona[]> {
    const res = await firstValueFrom(
      this.http.get<DevPersona[] | { items: DevPersona[] }>(this.cfg.api('/auth/dev-personas')),
    );
    const list = Array.isArray(res) ? res : (res?.items ?? []);
    return list.filter((p) => !(p.roles.length === 1 && p.roles[0] === 'Pipeline'));
  }

  async devLogin(persona: string): Promise<void> {
    const res = await firstValueFrom(
      this.http.post<DevToken>(this.cfg.api('/auth/dev-token'), { persona }),
    );
    this.setDevToken({ token: res.token, expiresAt: res.expiresAt, persona });
    // /me is the source of truth for roles and domains.
    await this.loadMe();
  }

  async entraLogin(): Promise<void> {
    if (!this.entra) throw new Error('Entra sign-in is not configured.');
    await this.entra.login();
  }

  async logout(): Promise<void> {
    this._me.set(null);
    this.setDevToken(null);
    if (this.mode() === 'entra' && this.entra) {
      await this.entra.logout();
      return;
    }
    await this.router.navigate(['/login']);
  }

  /** Clear the local session after the API rejected the token (401). */
  sessionExpired(): void {
    this._me.set(null);
    this.setDevToken(null);
    void this.router.navigate(['/login'], { queryParams: { expired: 1 } });
  }

  hasAnyRole(roles: Role[]): boolean {
    const mine = this.roles();
    return roles.some((r) => mine.includes(r));
  }

  canSee(key: NavKey): boolean {
    const item = NAV.find((n) => n.key === key);
    if (!item || !this.isAuthenticated()) return false;
    return item.roles.length === 0 || this.hasAnyRole(item.roles);
  }

  homePath(): string {
    return this.navItems()[0]?.path ?? '/forbidden';
  }

  private async loadMe(): Promise<void> {
    try {
      this._me.set(await firstValueFrom(this.http.get<Me>(this.cfg.api('/me'))));
    } catch (err) {
      this._me.set(null);
      this.setDevToken(null);
      throw err;
    }
  }

  private setDevToken(token: StoredToken | null): void {
    this._dev.set(token);
    try {
      if (token) sessionStorage.setItem(TOKEN_KEY, JSON.stringify(token));
      else sessionStorage.removeItem(TOKEN_KEY);
    } catch {
      /* storage unavailable: keep the token in memory only */
    }
  }
}

function readToken(): StoredToken | null {
  try {
    const raw = sessionStorage.getItem(TOKEN_KEY);
    if (!raw) return null;
    const t = JSON.parse(raw) as StoredToken;
    if (!t?.token) return null;
    if (t.expiresAt && Date.parse(t.expiresAt) <= Date.now()) return null;
    return t;
  } catch {
    return null;
  }
}

function describe(err: unknown): string {
  if (err && typeof err === 'object' && 'status' in err) {
    const status = (err as { status: number }).status;
    if (status === 0) return 'Cannot reach the DataTrust API. Check that the backend (or mock API) is running.';
    if (status === 401) return 'Your session has expired. Please sign in again.';
    return `Sign-in failed (HTTP ${status}).`;
  }
  return err instanceof Error ? err.message : 'Sign-in failed.';
}
