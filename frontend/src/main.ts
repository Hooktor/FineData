import { bootstrapApplication } from '@angular/platform-browser';
import { provideHttpClient } from '@angular/common/http';
import { provideRouter } from '@angular/router';
import { Shell } from './app/shell';
import { SourceList } from './app/source-list';
import { SourceForm } from './app/source-form';
import { Explorer } from './app/explorer';

bootstrapApplication(Shell, {providers: [provideHttpClient(), provideRouter([
  {path: '', pathMatch: 'full', redirectTo: 'sources'},
  {path: 'sources', component: SourceList},
  {path: 'sources/new', component: SourceForm},
  {path: 'sources/:id/edit', component: SourceForm},
  {path: 'explorer', component: Explorer},
  {path: 'explorer/:id', component: Explorer},
  {path: '**', redirectTo: 'sources'},
])]});
