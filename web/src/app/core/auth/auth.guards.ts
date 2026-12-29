import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { AuthService, NavKey } from './auth.service';

/** Signed-in users only; others go to /login with a return URL. */
export const authGuard: CanActivateFn = (_route, state) => {
  const auth = inject(AuthService);
  if (auth.isAuthenticated()) return true;
  return inject(Router).createUrlTree(['/login'], { queryParams: { returnUrl: state.url } });
};

/** Screen access by role. The API enforces permissions; this keeps users off screens they cannot use. */
export function areaGuard(area: NavKey): CanActivateFn {
  return () => {
    const auth = inject(AuthService);
    const router = inject(Router);
    if (!auth.isAuthenticated()) return router.createUrlTree(['/login']);
    return auth.canSee(area) ? true : router.createUrlTree(['/forbidden'], { queryParams: { area } });
  };
}

/** Keep signed-in users off the login page. */
export const loginPageGuard: CanActivateFn = () => {
  const auth = inject(AuthService);
  return auth.isAuthenticated() ? inject(Router).parseUrl(auth.homePath()) : true;
};
