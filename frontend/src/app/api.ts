import { HttpClient, HttpErrorResponse, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';

export interface Connector { engine: string; label: string; default_port: number; supported: boolean; tls_supported: boolean; modes: ('JDBC_BATCH' | 'CDC_STREAMING')[]; }
export const engineLabels: Readonly<Record<string, string>> = {
  sqlserver: 'Microsoft SQL Server', postgresql: 'PostgreSQL', mysql: 'MySQL'
};
export interface Input { engine: string; name: string; host: string; port: number; database: string; username: string; password: string; tls_enabled: boolean; trust_server_certificate: boolean; timeout_seconds: number; }
export type Status = 'CONNECTED' | 'FAILED' | 'UNTESTED' | 'TESTING';
export interface Source extends Omit<Input, 'password'> { id: string; status: Status; last_test_at: string | null; last_test_message: string | null; }
export interface Page<T> { items: T[]; page: number; size: number; total: number; }
export interface Step { name: string; status: string; message: string | null; duration_ms: number | null; }
export interface Diagnostic { id: string; status: string; steps: Step[]; created_at: string; expires_at: string; duration_ms: number | null; server_version: string | null; error: {detail?: string; code?: string} | null; }
export interface ForeignKey { name: string | null; position: number; column: string; referenced_catalog: string | null; referenced_schema: string | null; referenced_table: string; referenced_column: string; }
export interface Table { id: string; catalog: string; schema: string; name: string; type: string; primary_key: string[]; foreign_keys: ForeignKey[]; }
export interface Column { name: string; source_type: string; jdbc_type: number; nullable: boolean; precision: number | null; scale: number | null; ordinal: number; }
export interface Preview { columns: Column[]; rows: unknown[][]; truncated: boolean; }

export function message(error: unknown): string {
  if (error instanceof HttpErrorResponse) {
    if (!error.status) return 'FineData ne répond pas. Vérifiez que les services locaux sont démarrés.';
    return error.error?.detail ?? 'La demande n’a pas pu être traitée.';
  }
  return 'Une erreur inattendue est survenue.';
}

export function active(test?: Diagnostic): boolean {
  return !!test && ['QUEUED','RUNNING','CANCEL_REQUESTED'].includes(test.status);
}

@Injectable({providedIn: 'root'})
export class Api {
  private readonly http = inject(HttpClient);
  private readonly root = '/api/v1';
  connectors() { return this.get<Connector[]>('/connectors'); }
  list(search: string, status = '', page = 0, size = 15, engine = '') {
    return this.get<Page<Source>>('/sources', {search, status, page, size, engine});
  }
  source(id: string) { return this.get<Source>('/sources/' + id); }
  test(config: Input) { return firstValueFrom(this.http.post<Diagnostic>(this.root + '/connection-tests', config)); }
  retest(id: string) { return firstValueFrom(this.http.post<Diagnostic>(this.root + '/sources/' + id + '/test', null)); }
  diagnostic(id: string) { return this.get<Diagnostic>('/connection-tests/' + id); }
  cancel(id: string) { return firstValueFrom(this.http.delete<Diagnostic>(this.root + '/connection-tests/' + id)); }
  save(configuration: Input, test_id: string, id?: string) {
    const body = {configuration, test_id};
    return firstValueFrom(id ? this.http.put<Source>(this.root + '/sources/' + id, body)
      : this.http.post<Source>(this.root + '/sources', body));
  }
  delete(id: string) { return firstValueFrom(this.http.delete(this.root + '/sources/' + id)); }
  schemas(id: string) { return this.get<string[]>('/sources/' + id + '/schemas'); }
  tables(id: string, schema?: string, search = '', page = 0) {
    return this.get<Page<Table>>('/sources/' + id + '/tables', {schema: schema ?? '', search, page, size: 25});
  }
  table(id: string, table: string) { return this.get<Table>(this.tablePath(id,table)); }
  columns(id: string, table: string) { return this.get<Column[]>(this.tablePath(id,table) + '/columns'); }
  preview(id: string, table: string, limit: number) {
    return this.get<Preview>(this.tablePath(id,table) + '/preview', {limit});
  }
  private tablePath(id: string, table: string) { return '/sources/' + id + '/tables/' + table; }
  private get<T>(path: string, values: Record<string,string|number> = {}) {
    let params = new HttpParams();
    for (const [name,value] of Object.entries(values)) {
      if (value !== '') params = params.set(name,value);
    }
    return firstValueFrom(this.http.get<T>(this.root + path, {params}));
  }
}
