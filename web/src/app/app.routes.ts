import { inject } from '@angular/core';
import { Routes } from '@angular/router';
import { areaGuard, authGuard, loginPageGuard } from './core/auth/auth.guards';
import { AuthService } from './core/auth/auth.service';

/** Default dataset for the lineage screen (design mock-up, screen 3). */
export const DEFAULT_LINEAGE_DATASET = 'gold.fact_vendor_spend';

/** Feature screens are lazy-loaded; areas are guarded by role (the API enforces the same rules). */
export const routes: Routes = [
  {
    path: 'login',
    canActivate: [loginPageGuard],
    title: 'Sign in · DataTrust',
    loadComponent: () => import('./features/login/login.page').then((m) => m.LoginPage),
  },
  {
    path: '',
    loadComponent: () => import('./layout/shell').then((m) => m.Shell),
    canActivate: [authGuard],
    children: [
      {
        path: '',
        pathMatch: 'full',
        redirectTo: () => {
          const auth = inject(AuthService);
          return auth.isAuthenticated() ? auth.homePath() : '/login';
        },
      },
      {
        path: 'catalogue',
        canActivate: [areaGuard('catalogue')],
        loadComponent: () => import('./features/catalogue/catalogue.page').then((m) => m.CataloguePage),
      },
      {
        path: 'datasets/:id',
        canActivate: [areaGuard('catalogue')],
        loadComponent: () => import('./features/dataset/dataset.page').then((m) => m.DatasetPage),
      },
      {
        path: 'quality',
        canActivate: [areaGuard('quality')],
        loadComponent: () => import('./features/quality/quality.page').then((m) => m.QualityPage),
      },
      { path: 'lineage', pathMatch: 'full', redirectTo: `lineage/${DEFAULT_LINEAGE_DATASET}` },
      {
        path: 'lineage/:id',
        canActivate: [areaGuard('lineage')],
        loadComponent: () => import('./features/lineage/lineage.page').then((m) => m.LineagePage),
      },
      {
        path: 'issues',
        canActivate: [areaGuard('issues')],
        loadComponent: () => import('./features/issues/issues.page').then((m) => m.IssuesPage),
      },
      {
        path: 'approvals',
        canActivate: [areaGuard('approvals')],
        loadComponent: () => import('./features/approvals/approvals.page').then((m) => m.ApprovalsPage),
      },
      {
        path: 'admin',
        canActivate: [areaGuard('admin')],
        loadComponent: () => import('./features/admin/admin.page').then((m) => m.AdminPage),
      },
      {
        path: 'forbidden',
        loadComponent: () => import('./features/misc/message.page').then((m) => m.MessagePage),
        data: { kind: 'forbidden' },
      },
      {
        path: '**',
        loadComponent: () => import('./features/misc/message.page').then((m) => m.MessagePage),
        data: { kind: 'not-found' },
      },
    ],
  },
];
