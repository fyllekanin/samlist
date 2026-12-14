import { Routes } from '@angular/router';
import { PrivacyPageComponent } from './pages/privacy-page/privacy-page.component';
import { TermsPageComponent } from './pages/terms-page/terms-page.component';
import { WorkspacePageComponent } from './pages/workspace-page/workspace-page.component';

export const APP_ROUTES: Routes = [
  { path: '', component: WorkspacePageComponent },
  {
    path: 'test',
    loadComponent: () =>
      import('./pages/test-redesign-page/test-redesign-page.component').then((m) => m.TestRedesignPageComponent),
  },
  { path: 'privacy', component: PrivacyPageComponent },
  { path: 'terms', component: TermsPageComponent },
  { path: '**', redirectTo: '' },
];
