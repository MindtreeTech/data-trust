import { ChangeDetectionStrategy, Component, inject, input, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { Router } from '@angular/router';
import { DevPersona } from '../../core/api/api.models';
import { errorMessage } from '../../core/api/api.service';
import { AuthService } from '../../core/auth/auth.service';
import { Icon } from '../../shared/icon';
import { StateView } from '../../shared/state-view';

/** Sign-in. Dev mode lists the seeded personas; Entra mode redirects to Microsoft sign-in. */
@Component({
  selector: 'dt-login-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatButtonModule, MatProgressSpinnerModule, StateView, Icon],
  template: `
    <main class="dt-login">
      <section class="dt-login__card dt-card" aria-labelledby="login-title">
        <div class="dt-login__brand">DataTrust</div>
        <h1 id="login-title">Sign in</h1>
        <p class="dt-muted">Data catalogue and quality portal.</p>

        @if (expired()) {
          <div class="dt-banner dt-banner--warn" role="status"><dt-icon name="warning" [size]="18" /> Your session has ended. Please sign in again.</div>
        }
        @if (auth.initError(); as err) {
          <div class="dt-banner dt-banner--bad" role="alert"><dt-icon name="warning" [size]="18" /> {{ err }}</div>
        }
        @if (error(); as err) {
          <div class="dt-banner dt-banner--bad" role="alert"><dt-icon name="warning" [size]="18" /> {{ err }}</div>
        }

        @if (auth.mode() === 'entra') {
          <button mat-flat-button type="button" class="dt-login__entra" (click)="entra()" [disabled]="busy()">Sign in with Microsoft</button>
        } @else {
          <p class="dt-login__hint">Local development: choose a demo persona. Each persona has different roles and domains.</p>
          @if (loading()) {
            <dt-state kind="loading" message="Loading personas…" />
          } @else if (personas().length === 0 && !error()) {
            <dt-state kind="empty" message="No personas found. Is the backend running with AUTH_MODE=dev?" />
          } @else {
            <ul class="dt-login__personas" role="list">
              @for (p of personas(); track p.persona) {
                <li>
                  <button type="button" class="dt-persona" (click)="devLogin(p)" [disabled]="busy()">
                    <span class="dt-persona__name">{{ p.name }}</span>
                    <span class="dt-persona__meta">{{ p.roles.join(', ') }} · {{ domains(p) }}</span>
                    @if (busyPersona() === p.persona) {
                      <mat-spinner diameter="18" />
                    }
                  </button>
                </li>
              }
            </ul>
          }
        }
        <p class="dt-login__note">All data in this environment is synthetic.</p>
      </section>
    </main>
  `,
  styles: `
    .dt-login { min-height: 100vh; display: flex; align-items: center; justify-content: center; padding: 24px; background: var(--dt-bg); }
    .dt-login__card { width: min(520px, 100%); padding: 28px; }
    .dt-login__brand { font-size: 20px; font-weight: 700; color: var(--dt-brand); }
    h1 { margin: 12px 0 4px; font-size: 22px; }
    .dt-login__hint { font-size: 13px; }
    .dt-login__personas { list-style: none; padding: 0; margin: 8px 0; display: flex; flex-direction: column; gap: 8px; }
    .dt-persona { width: 100%; display: grid; grid-template-columns: 1fr auto; text-align: left; gap: 2px 8px; padding: 10px 12px; background: #fff; border: 1px solid var(--dt-border); border-radius: 6px; font: inherit; cursor: pointer; }
    .dt-persona:hover:not([disabled]) { border-color: var(--dt-brand); background: var(--dt-brand-soft); }
    .dt-persona__name { font-weight: 600; }
    .dt-persona__meta { grid-column: 1; font-size: 12px; color: var(--dt-text-muted); }
    .dt-persona mat-spinner { grid-row: 1 / span 2; grid-column: 2; align-self: center; }
    .dt-login__entra { margin: 12px 0; }
    .dt-login__note { font-size: 12px; color: var(--dt-text-muted); margin-bottom: 0; }
    .dt-banner { margin: 8px 0; }
  `,
})
export class LoginPage {
  protected readonly auth = inject(AuthService);
  private readonly router = inject(Router);

  readonly returnUrl = input<string | undefined>();
  readonly expired = input<string | undefined>();

  protected readonly personas = signal<DevPersona[]>([]);
  protected readonly loading = signal(false);
  protected readonly busy = signal(false);
  protected readonly busyPersona = signal<string | null>(null);
  protected readonly error = signal<string | null>(null);

  constructor() {
    if (this.auth.mode() === 'dev') void this.load();
  }

  protected domains(p: DevPersona): string {
    return p.domains.includes('*') ? 'all domains' : p.domains.join(', ');
  }

  protected async devLogin(p: DevPersona): Promise<void> {
    this.busy.set(true);
    this.busyPersona.set(p.persona);
    this.error.set(null);
    try {
      await this.auth.devLogin(p.persona);
      await this.router.navigateByUrl(this.safeReturnUrl() ?? this.auth.homePath());
    } catch (err) {
      this.error.set(errorMessage(err));
    } finally {
      this.busy.set(false);
      this.busyPersona.set(null);
    }
  }

  protected async entra(): Promise<void> {
    this.busy.set(true);
    try {
      await this.auth.entraLogin();
    } catch (err) {
      this.error.set(errorMessage(err));
      this.busy.set(false);
    }
  }

  private async load(): Promise<void> {
    this.loading.set(true);
    try {
      this.personas.set(await this.auth.devPersonas());
    } catch (err) {
      this.error.set(errorMessage(err));
    } finally {
      this.loading.set(false);
    }
  }

  /** Only same-app paths are allowed as return URLs. */
  private safeReturnUrl(): string | null {
    const url = this.returnUrl();
    return url && url.startsWith('/') && !url.startsWith('//') && !url.startsWith('/login') && !url.startsWith('/forbidden')
      ? url
      : null;
  }
}
