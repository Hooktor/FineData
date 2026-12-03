import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { ExportRequest } from './storage-api';

export type Transform = 'IDENTITY' | 'DAY' | 'MONTH';
export interface IcebergPartition { transform: Transform; column: string; }
export interface IcebergTable {
  id: string; name: string; table: string; published_at: string;
  partition: IcebergPartition | null; source_job: string;
}
export interface Snapshot {
  snapshot_id: string; parent_id: string | null; committed_at: string; operation: string;
  added_files: number | null; removed_files: number | null; added_rows: number | null; removed_rows: number | null;
}
export interface Metadata {
  table: IcebergTable; location: string; rows: number; bytes: number; files: number; snapshot: Snapshot;
  modified_at: string; fields: {name: string; type: string; policy: string}[];
}
export interface IcebergPartitionInfo {key: string; rows: number; files: number; bytes: number;}
export interface IcebergFile {path: string; bytes: number; rows: number;}
export interface IcebergOperation {
  id: string; table_id: string; job_id: string | null; kind: 'CREATE' | 'APPEND' | 'ADD_COLUMN';
  state: 'PENDING' | 'RUNNING' | 'FAILED' | 'COMPLETED' | 'UNCERTAIN';
  staging_ms: number | null; write_ms: number | null; verification_ms: number | null;
  snapshot_id: string | null; error: string | null;
}
export interface Preview {snapshot_id: string; historical: boolean; columns: string[]; rows: (string | null)[][]; truncated: boolean;}
export interface Delta {from: string; to: string; from_rows: number; to_rows: number; delta: number;}

@Injectable({providedIn: 'root'})
export class IcebergApi {
  private readonly http = inject(HttpClient);
  private readonly root = '/api/v1/iceberg';
  async available() {
    try { await this.tables(); return true; }
    catch (error) {
      if (error instanceof HttpErrorResponse && error.status === 404) return false;
      throw error;
    }
  }
  tables() { return this.get<IcebergTable[]>('/tables'); }
  table(id: string) { return this.get<Metadata>('/tables/' + id); }
  partitions(id: string) { return this.get<IcebergPartitionInfo[]>('/tables/' + id + '/partitions'); }
  files(id: string) { return this.get<IcebergFile[]>('/tables/' + id + '/files'); }
  snapshots(id: string) { return this.get<Snapshot[]>('/tables/' + id + '/snapshots'); }
  operation(id: string) { return this.get<IcebergOperation>('/operations/' + id); }
  preview(id: string, snapshot?: string, at?: string) {
    return this.get<Preview>('/tables/' + id + '/preview', snapshot ? {snapshot} : at ? {at} : {});
  }
  compare(id: string, from: string, to: string) {
    return this.get<Delta>('/tables/' + id + '/compare', {from, to});
  }
  create(name: string, ingestion: ExportRequest, partition: IcebergPartition | null, key: string) {
    return this.post('/tables', {name, ingestion, partition}, key);
  }
  append(id: string, job_id: string, key: string) { return this.post('/tables/' + id + '/append', {job_id}, key); }
  evolve(id: string, name: string, type: string, key: string) { return this.post('/tables/' + id + '/columns', {name, type}, key); }
  private get<T>(route: string, params: Record<string, string> = {}) {
    return firstValueFrom(this.http.get<T>(this.root + route, {params}));
  }
  private post(route: string, data: unknown, key: string) {
    return firstValueFrom(this.http.post<IcebergOperation>(this.root + route, data, {headers: {'Idempotency-Key': key}}));
  }
}
