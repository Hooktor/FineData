import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { Page } from './api';

export type Policy = 'NONE' | 'FULL_MASK' | 'PARTIAL_MASK' | 'HASH' | 'NULLIFY' | 'EXCLUDE';
export const policyLabels: Record<Policy, string> = {
  NONE: 'Valeur originale', FULL_MASK: 'Masquage total', PARTIAL_MASK: 'Masquage partiel',
  HASH: 'HMAC-SHA-256', NULLIFY: 'Remplacer par NULL', EXCLUDE: 'Exclure',
};
export type Format = 'PARQUET' | 'CSV';
export type Compression = 'UNCOMPRESSED' | 'SNAPPY' | 'ZSTD' | 'GZIP';
export const jobLabels = { PENDING: 'En attente', RUNNING: 'En cours', COMPLETED: 'Terminé', FAILED: 'Échec' };
export type JobStatus = keyof typeof jobLabels;
export interface ExportRequest {
  source_id: string;
  table_id: string;
  columns: { name: string; policy: Policy }[];
  destination: string;
  format: Format;
  compression: Compression;
  partition_by: string[];
  batch_size: number;
  fetch_size: number;
}
export interface Metrics {
  rows_read: number; rows_written: number; files: number; partitions: number; bytes: number;
  columns_exported: number; columns_protected: number; extraction_ms: number; transformation_ms: number;
  writing_ms: number; upload_ms: number; duration_ms: number; rows_per_second: number;
}
export interface Job {
  id: string;
  status: JobStatus;
  stage: 'PENDING' | 'EXTRACTING' | 'VALIDATING' | 'COMPLETED' | 'FAILED';
  schema: string | null;
  table: string | null;
  request: ExportRequest;
  created_at: string;
  started_at: string | null;
  finished_at: string | null;
  metrics: Metrics;
  error: string | null;
}
export interface ProtectedPreview { columns: string[]; rows: (string | null)[][]; }
export interface JobResult {
  data_uri: string;
  manifest_uri: string;
  files: { key: string; bytes: number; rows: number; sha256: string }[];
  checks: { name: string; status: 'PASS' | 'FAIL' | 'SKIPPED'; message: string }[];
}

@Injectable({ providedIn: 'root' })
export class StorageApi {
  private readonly http = inject(HttpClient);
  private readonly root = '/api/v1/storage';

  preview(request: ExportRequest) {
    return firstValueFrom(this.http.post<ProtectedPreview>(this.root + '/preview', request));
  }

  submit(request: ExportRequest, key: string) {
    return firstValueFrom(this.http.post<Job>(this.root + '/jobs', request, { headers: { 'Idempotency-Key': key } }));
  }

  jobs(query: Record<string, string | number>) {
    let params = new HttpParams();
    for (const [key, value] of Object.entries(query)) {
      if (value !== '') params = params.set(key, value);
    }
    return firstValueFrom(this.http.get<Page<Job>>(this.root + '/jobs', { params }));
  }

  job(id: string) { return firstValueFrom(this.http.get<Job>(this.root + '/jobs/' + id)); }
  result(id: string) { return firstValueFrom(this.http.get<JobResult>(this.root + '/jobs/' + id + '/result')); }
}

export function isActive(job: Job) { return job.status === 'PENDING' || job.status === 'RUNNING'; }
