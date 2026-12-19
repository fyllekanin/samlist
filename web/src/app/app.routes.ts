import { Routes } from '@angular/router';

export const APP_ROUTES: Routes = [
  {
    path: '',
    loadComponent: () =>
      import('./pages/workspace-page/workspace-page.component').then((m) => m.WorkspacePageComponent),
  },
  {
    path: 'c/:roomId',
    loadComponent: () =>
      import('./pages/workspace-page/workspace-page.component').then((m) => m.WorkspacePageComponent),
  },
  {
    path: 's/:roomId',
    loadComponent: () =>
      import('./pages/workspace-page/workspace-page.component').then((m) => m.WorkspacePageComponent),
  },
  { path: 'test', redirectTo: '' },
  {
    path: 'privacy',
    loadComponent: () =>
      import('./pages/privacy-page/privacy-page.component').then((m) => m.PrivacyPageComponent),
  },
  {
    path: 'terms',
    loadComponent: () =>
      import('./pages/terms-page/terms-page.component').then((m) => m.TermsPageComponent),
  },
  { path: '**', redirectTo: '' },
];
