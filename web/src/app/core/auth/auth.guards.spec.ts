import { computed, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { ActivatedRouteSnapshot, Router, RouterStateSnapshot, UrlTree, provideRouter } from '@angular/router';
import { areaGuard, authGuard, loginPageGuard } from './auth.guards';
import { AuthService, NavKey } from './auth.service';

class FakeAuth {
  readonly signedIn = signal(false);
  readonly visible = signal<NavKey[]>([]);
  readonly isAuthenticated = computed(() => this.signedIn());
  canSee(k: NavKey) {
    return this.visible().includes(k);
  }
  homePath() {
    return this.visible().length ? `/${this.visible()[0]}` : '/forbidden';
  }
}

describe('auth guards', () => {
  let auth: FakeAuth;
  const route = {} as ActivatedRouteSnapshot;
  const state = (url: string) => ({ url }) as RouterStateSnapshot;
  const run = <T>(fn: () => T) => TestBed.runInInjectionContext(fn);
  const url = (r: unknown) => TestBed.inject(Router).serializeUrl(r as UrlTree);

  beforeEach(() => {
    auth = new FakeAuth();
    TestBed.configureTestingModule({ providers: [provideRouter([]), { provide: AuthService, useValue: auth }] });
  });

  it('authGuard sends signed-out users to login with a return URL', () => {
    expect(url(run(() => authGuard(route, state('/issues?view=mine'))))).toBe('/login?returnUrl=%2Fissues%3Fview%3Dmine');
  });

  it('authGuard lets signed-in users through', () => {
    auth.signedIn.set(true);
    expect(run(() => authGuard(route, state('/catalogue')))).toBe(true);
  });

  it('areaGuard allows areas the roles can see', () => {
    auth.signedIn.set(true);
    auth.visible.set(['catalogue', 'admin']);
    expect(run(() => areaGuard('admin')(route, state('/admin')))).toBe(true);
  });

  it('areaGuard blocks admin for consumers', () => {
    auth.signedIn.set(true);
    auth.visible.set(['catalogue', 'quality']);
    expect(url(run(() => areaGuard('admin')(route, state('/admin'))))).toBe('/forbidden?area=admin');
  });

  it('areaGuard sends signed-out users to login', () => {
    expect(url(run(() => areaGuard('issues')(route, state('/issues'))))).toBe('/login');
  });

  it('loginPageGuard sends signed-in users home', () => {
    auth.signedIn.set(true);
    auth.visible.set(['catalogue']);
    expect(url(run(() => loginPageGuard(route, state('/login'))))).toBe('/catalogue');
  });
});
