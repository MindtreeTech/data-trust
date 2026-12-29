import { HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { catchError, from, switchMap, throwError } from 'rxjs';
import { AppConfigService } from '../config/app-config';
import { AuthService } from './auth.service';

/** Endpoints that must work before sign-in (dev mode only). */
const PUBLIC = ['/v1/auth/dev-personas', '/v1/auth/dev-token'];

/** Adds the bearer token (dev JWT or Entra token for apiScope) to DataTrust API calls only. */
export const authInterceptor: HttpInterceptorFn = (req, next) => {
  const base = inject(AppConfigService).apiBase();
  const isApi = req.url === base || req.url.startsWith(`${base}/`);
  if (!isApi || PUBLIC.some((p) => req.url.startsWith(`${base}${p}`))) {
    return next(req);
  }
  const auth = inject(AuthService);
  return from(auth.accessToken()).pipe(
    switchMap((token) =>
      next(token ? req.clone({ setHeaders: { Authorization: `Bearer ${token}` } }) : req),
    ),
    catchError((err: unknown) => {
      if (err instanceof HttpErrorResponse && err.status === 401 && !req.url.endsWith('/v1/me')) {
        auth.sessionExpired();
      }
      return throwError(() => err);
    }),
  );
};
