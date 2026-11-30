import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { Page } from './api';

export interface CatalogField {
  name: string; source_name: string; type: string; precision: number | null; scale: number | null;
  nullable: boolean; partition: boolean; policy: string;
}
export type PublicationState = 'PENDING' | 'PUBLISHING' | 'PUBLISHED' | 'FAILED';
export const publicationLabels: Record<PublicationState, string> = {
  PENDING: 'En attente', PUBLISHING: 'Publication', PUBLISHED: 'Publié', FAILED: 'Échec',
};
export interface Dataset {
  id: string; name: string; source_id: string; source_name: string | null; source_schema: string; source_table: string;
  catalog: string; schema: string; table: string; format: string; compression: string;
  rows: number; columns: number; bytes: number; files: number; partitions: number;
  data_uri: string; manifest_uri: string; sql_location: string | null; created_at: string;
  published_at: string | null; state: PublicationState; error: string | null; fields: CatalogField[];
  checks: { name: string; status: string; message: string }[]; selections: { name: string; policy: string }[];
}
export interface CatalogObject {
  key: string; partition: string; format: string; bytes: number; rows: number; sha256: string; last_modified: string;
}
export interface SavedQuery {
  id: string; sql: string; state: 'RUNNING' | 'COMPLETED' | 'FAILED'; created_at: string;
  duration_ms: number | null; trino_query_id: string | null; row_count: number | null; error: string | null;
}
export interface SqlResults {
  columns: { name: string; type: string }[]; rows: (string | null)[][]; truncated: boolean;
  processed_rows: number | null; processed_bytes: number | null; cpu_ms: number | null;
}

@Injectable({ providedIn: 'root' })
export class CatalogApi {
  private readonly http = inject(HttpClient);
  private readonly root = '/api/v1';
  private readonly path = '/storage/datasets';

  datasets(query: Record<string, string | number | boolean>, catalog = false) {
    return this.get<Page<Dataset>>(catalog ? '/catalogs/lake/finedata/tables' : this.path, query);
  }
  namespaces() { return this.get<{name: string}[]>('/catalogs'); }
  schemas(catalog: string) { return this.get<{name: string}[]>('/catalogs/' + encodeURIComponent(catalog) + '/schemas'); }
  dataset(id: string) { return this.get<Dataset>(this.path + '/' + id); }
  files(id: string, prefix: string, page: number) {
    return this.get<CatalogObject[]>(this.path + '/' + id + '/files', { prefix, page, size: 25 });
  }
  partitions(id: string) { return this.get<string[]>(this.path + '/' + id + '/partitions'); }
  publish(id: string) { return firstValueFrom(this.http.post<Dataset>(this.root + this.path + '/' + id + '/publication', null)); }
  submit(sql: string) { return firstValueFrom(this.http.post<SavedQuery>(this.root + '/queries', { sql })); }
  query(id: string) { return this.get<SavedQuery>('/queries/' + id); }
  results(id: string) { return this.get<SqlResults>('/queries/' + id + '/results'); }
  history(page = 0) { return this.get<Page<SavedQuery>>('/queries', { page, size: 15 }); }

  private get<T>(path: string, values: Record<string, string | number | boolean> = {}) {
    let params = new HttpParams();
    for (const [key, value] of Object.entries(values)) if (value !== '') params = params.set(key, value);
    return firstValueFrom(this.http.get<T>(this.root + path, { params }));
  }
}
