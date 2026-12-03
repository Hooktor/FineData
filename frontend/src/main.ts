import { bootstrapApplication } from '@angular/platform-browser';
import { provideHttpClient } from '@angular/common/http';
import { provideRouter } from '@angular/router';
import { Shell } from './app/shell';
import { SourceList } from './app/source-list';
import { SourceForm } from './app/source-form';
import { Explorer } from './app/explorer';
import { IngestionWizard } from './app/ingestion-wizard';
import { StorageJobs, StorageJobDetails } from './app/storage-jobs';
import { CatalogList, DatasetDetails } from './app/catalog-pages';
import { BenchmarkOverview, Dashboard } from './app/benchmark-pages';
import { BenchmarkEditor } from './app/benchmark-editor';
import { BenchmarkResults } from './app/benchmark-results';
import { IcebergList, IcebergDetail, IcebergOperationPage } from './app/iceberg-pages';
import { SqlExplorer } from './app/sql-explorer';

bootstrapApplication(Shell, {providers: [provideHttpClient(), provideRouter([
  {path: '', pathMatch: 'full', redirectTo: 'dashboard'},
  {path: 'dashboard', component: Dashboard},
  {path: 'benchmarks', component: BenchmarkOverview},
  {path: 'benchmarks/new', component: BenchmarkEditor},
  {path: 'benchmarks/:id', component: BenchmarkResults},
  {path: 'sources', component: SourceList},
  {path: 'sources/new', component: SourceForm},
  {path: 'sources/:id/edit', component: SourceForm},
  {path: 'explorer', component: Explorer},
  {path: 'explorer/:id', component: Explorer},
  {path: 'explorer/:source/ingest/:table', component: IngestionWizard},
  {path: 'storage/jobs', component: StorageJobs},
  {path: 'storage/jobs/:id', component: StorageJobDetails},
  {path: 'storage', component: CatalogList},
  {path: 'storage/datasets/:id', component: DatasetDetails},
  {path: 'catalog', component: CatalogList, data: {catalog: true}},
  {path: 'catalog/iceberg', component: IcebergList},
  {path: 'catalog/iceberg/operations/:id', component: IcebergOperationPage},
  {path: 'catalog/iceberg/:id', component: IcebergDetail},
  {path: 'catalog/:id', component: DatasetDetails, data: {catalog: true}},
  {path: 'sql', component: SqlExplorer},
  {path: '**', redirectTo: 'dashboard'},
])]});
