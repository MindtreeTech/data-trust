import { BreakpointObserver } from '@angular/cdk/layout';
import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatMenuModule } from '@angular/material/menu';
import { MatSidenavModule } from '@angular/material/sidenav';
import { MatSnackBar } from '@angular/material/snack-bar';
import { NavigationEnd, Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { filter, map } from 'rxjs';
import { DevPersona } from '../core/api/api.models';
import { errorMessage } from '../core/api/api.service';
import { AuthService } from '../core/auth/auth.service';
import { Icon } from '../shared/icon';
import { PageTitle } from '../shared/page-title';

/** Signed-in layout: navy sidebar, top bar with page title, demo-data tag and the user, then the page. */
@Component({
  selector: 'dt-shell',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterOutlet, RouterLink, RouterLinkActive, MatSidenavModule, MatButtonModule, MatMenuModule, Icon],
  template: `
    <a class="dt-skip-link" href="#main">Skip to content</a>
    <mat-sidenav-container class="dt-shell">
      <mat-sidenav
        class="dt-sidebar"
        [mode]="compact() ? 'over' : 'side'"
        [opened]="!compact() || menuOpen()"
        (closed)="menuOpen.set(false)"
        [fixedInViewport]="compact()"
      >
        <div class="dt-brand">DataTrust</div>
        <nav aria-label="Main">
          @for (item of auth.navItems(); track item.key) {
            <a
              class="dt-nav-link"
              [routerLink]="item.path"
              routerLinkActive="dt-nav-link--active"
              ariaCurrentWhenActive="page"
              (click)="menuOpen.set(false)"
              >{{ item.label }}</a
            >
          }
        </nav>
      </mat-sidenav>

      <mat-sidenav-content class="dt-content">
        <header class="dt-topbar">
          @if (compact()) {
            <button mat-icon-button type="button" (click)="menuOpen.set(true)" aria-label="Open navigation">
              <dt-icon name="menu" />
            </button>
          }
          <h1 class="dt-topbar__title">{{ title.heading() }}</h1>
          <span class="dt-topbar__tag">Synthetic demo data</span>
          <span class="dt-spacer"></span>
          @if (auth.me(); as me) {
            <button type="button" class="dt-user" [matMenuTriggerFor]="userMenu" (menuOpened)="loadPersonas()" [attr.aria-label]="'Account menu for ' + me.name">
              {{ me.name }}
            </button>
          }
          <mat-menu #userMenu="matMenu" xPosition="before">
            @if (auth.mode() === 'dev') {
              <div class="dt-menu-heading" mat-menu-item disabled>Switch persona (dev)</div>
              @for (p of personas(); track p.persona) {
                <button mat-menu-item type="button" (click)="switchTo(p)" [disabled]="p.persona === auth.persona()">
                  <span>{{ p.name }}</span>
                </button>
              }
            }
            <button mat-menu-item type="button" (click)="auth.logout()"><dt-icon name="logout" [size]="18" /> Sign out</button>
          </mat-menu>
        </header>
        <main id="main" class="dt-main" tabindex="-1">
          <router-outlet />
        </main>
      </mat-sidenav-content>
    </mat-sidenav-container>
  `,
  styles: `
    :host { display: block; height: 100vh; }
    .dt-shell { height: 100%; background: var(--dt-bg); }
    .dt-sidebar { width: 190px; background: var(--dt-brand); color: #fff; border-right: none; border-radius: 0; padding: 18px 10px; }
    .dt-brand { font-size: 19px; font-weight: 700; padding: 4px 10px 22px; letter-spacing: 0.2px; }
    nav { display: flex; flex-direction: column; gap: 4px; }
    .dt-nav-link { display: block; padding: 9px 10px; border-radius: 6px; color: #e6e6f5; text-decoration: none; font-size: 14px; }
    .dt-nav-link:hover { background: rgba(255, 255, 255, 0.08); color: #fff; }
    .dt-nav-link:focus-visible { outline: 2px solid #fff; outline-offset: -2px; }
    .dt-nav-link--active { background: rgba(255, 255, 255, 0.16); color: #fff; font-weight: 600; }
    .dt-content { display: flex; flex-direction: column; min-height: 100%; }
    .dt-topbar { display: flex; align-items: center; gap: 10px; padding: 8px 20px; background: #fff; border-bottom: 1px solid var(--dt-border); min-height: 54px; }
    .dt-topbar__title { margin: 0; font-size: 19px; font-weight: 700; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
    .dt-topbar__tag { font-size: 11px; color: var(--dt-text-muted); white-space: nowrap; }
    .dt-user { background: none; border: none; font: inherit; font-size: 13px; color: var(--dt-text-muted); cursor: pointer; padding: 6px 4px; min-height: 32px; white-space: nowrap; }
    .dt-user:hover { color: var(--dt-text); text-decoration: underline; }
    .dt-main { padding: 16px 20px 32px; flex: 1; outline: none; }
    .dt-menu-heading { font-size: 12px; }
    @media (max-width: 599.98px) { .dt-topbar__tag { display: none; } .dt-main { padding: 12px; } }
  `,
})
export class Shell {
  protected readonly auth = inject(AuthService);
  protected readonly title = inject(PageTitle);
  private readonly router = inject(Router);
  private readonly snack = inject(MatSnackBar);

  protected readonly compact = toSignal(
    inject(BreakpointObserver).observe('(max-width: 959.98px)').pipe(map((r) => r.matches)),
    { initialValue: false },
  );
  protected readonly menuOpen = signal(false);
  protected readonly personas = signal<DevPersona[]>([]);
  protected readonly hasPersonas = computed(() => this.personas().length > 0);

  constructor() {
    // Move focus to the page after navigation so keyboard and screen-reader users land on new content.
    this.router.events.pipe(filter((e) => e instanceof NavigationEnd), takeUntilDestroyed()).subscribe(() => {
      queueMicrotask(() => document.getElementById('main')?.focus({ preventScroll: true }));
    });
  }

  protected async loadPersonas(): Promise<void> {
    if (this.auth.mode() !== 'dev' || this.hasPersonas()) return;
    try {
      this.personas.set(await this.auth.devPersonas());
    } catch (err) {
      this.snack.open(`Could not load personas: ${errorMessage(err)}`, 'Close', { duration: 5000 });
    }
  }

  protected async switchTo(p: DevPersona): Promise<void> {
    try {
      await this.auth.devLogin(p.persona);
      const url = this.router.url;
      // Re-run guards and reload data for the new persona.
      await this.router.navigateByUrl('/', { skipLocationChange: true });
      await this.router.navigateByUrl(this.auth.canSee('admin') || !url.startsWith('/admin') ? url : this.auth.homePath());
      this.snack.open(`Signed in as ${p.name}.`, 'Close', { duration: 3000 });
    } catch (err) {
      this.snack.open(`Could not switch persona: ${errorMessage(err)}`, 'Close', { duration: 5000 });
    }
  }
}
