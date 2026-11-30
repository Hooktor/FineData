import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { Page } from './api';
import { Compression, Format, Policy } from './storage-api';

export type ReferenceQuery = 'COUNT' | 'SUM' | 'STATUS' | 'PERIOD' | 'PARTITION_FILTER' | 'PROJECTION';
export const referenceLabels: Record<ReferenceQuery, string> = {
  COUNT: 'Nombre de lignes', SUM: 'Somme exacte', STATUS: 'Agrégation par statut',
  PERIOD: 'Filtre sur une période', PARTITION_FILTER: 'Filtre sur une date', PROJECTION: 'Projection',
};

export interface Scenario {
  label: string; format: Format; compression: Compression; partition_by: string[]; batch_size: number;
}
export interface BenchmarkRequest {
  name: string; source_id: string; table_id: string;
  columns: {name: string; policy: Policy}[]; scenarios: Scenario[];
  fetch_size: number; warmup: number; repetitions: number; queries: ReferenceQuery[];
  amount_column?: string; status_column?: string; date_column?: string;
  period_start?: string; period_end?: string; projection: string[];
}
export interface Campaign {
  id: string; request: BenchmarkRequest; environment: Record<string, unknown>;
  state: 'DRAFT' | 'PENDING' | 'RUNNING' | 'COMPLETED' | 'FAILED';
  completed_runs: number; expected_runs: number;
  created_at: string; started_at: string | null; finished_at: string | null; error: string | null;
}
export interface Run {
  ordinal: number; scenario_index: number; repetition: number; warmup: boolean; job_id: string | null;
  state: string; error: string | null;
  result: {
    sql_mode?: string; native_csv_sql?: string;
    ingestion?: {metrics: Record<string, number>};
    storage?: Record<string, number | null>;
    publication?: Record<string, number | string | null>;
    integrity?: {trino_path: string; rows: number; mask_violations?: number; missing_rows?: number; additional_rows?: number};
    queries?: Partial<Record<ReferenceQuery, {
      execution: {sql: string; duration_ms: number | null; trino_query_id: string | null};
      result: {rows: (string | null)[][]; columns: {name: string; type: string}[]; processed_rows: number | null;
        processed_bytes: number | null; elapsed_time_ms: number | null; physical_input_bytes: number | null};
    }>>;
  } | null;
}
export interface Statistic {n: number; min: number; max: number; mean: number; median: number;}
export interface ScenarioSummary {
  scenario_index: number; configuration: Scenario; sql_mode: string; completed_samples: number;
  metrics: Record<string, Statistic | undefined>;
}
export interface Delta {reference_median: number; candidate_median: number; reduction_percent: number | null;}
export interface Pair {
  reference_index: number; candidate_index: number; factor: 'FORMAT' | 'CODEC' | 'PARTITION' | 'BATCH_SIZE';
  sql_comparable: boolean; metrics: Record<string, Delta | undefined>;
}
export interface Comparison {scenarios: ScenarioSummary[]; pairs: Pair[];}
export interface DashboardSummary {
  sources: number; datasets: number; successful_jobs: number; failed_jobs: number; original_bytes: number;
  benchmark_campaigns: number; recent: {id: string; kind: string; name: string; state: string; at: string}[];
}

export const benchmarkStates: Record<string, string> = {
  DRAFT: 'Brouillon', PENDING: 'En attente', RUNNING: 'En cours', COMPLETED: 'Terminé', FAILED: 'Échec',
};
export const sqlModeLabel = (mode: string) => mode === 'PARQUET_DERIVED_FROM_CSV' ? 'CSV → Parquet dérivé' : 'Parquet natif';
export const magnitude = (amount: number, precision = 1) => new Intl.NumberFormat('fr-FR', {maximumFractionDigits: precision}).format(amount);
export const bytes = (amount: number) => {
  const units = ['o', 'Kio', 'Mio', 'Gio', 'Tio'];
  const exponent = amount > 0 ? Math.min(4, Math.floor(Math.log(amount) / Math.log(1024))) : 0;
  return magnitude(amount / 1024 ** exponent, exponent === 0 ? 0 : 2) + ' ' + units[exponent];
};
export const duration = (amount: number) => amount < 1000 ? magnitude(amount) + ' ms' : magnitude(amount / 1000, 2) + ' s';

@Injectable({providedIn: 'root'})
export class BenchmarkApi {
  private readonly http = inject(HttpClient);
  private readonly root = '/api/v1';
  history(page = 0) { return this.get<Page<Campaign>>('/benchmarks?page=' + page + '&size=15'); }
  campaign(id: string) { return this.get<Campaign>('/benchmarks/' + id); }
  results(id: string) { return this.get<Run[]>('/benchmarks/' + id + '/results'); }
  compare(id: string) { return this.get<Comparison>('/benchmarks/' + id + '/compare'); }
  dashboard() { return this.get<DashboardSummary>('/dashboard/summary'); }
  exportUrl(id: string, format: 'json' | 'csv') { return this.root + '/benchmarks/' + id + '/export?format=' + format; }
  create(request: BenchmarkRequest) { return firstValueFrom(this.http.post<Campaign>(this.root + '/benchmarks', request)); }
  launch(id: string) { return firstValueFrom(this.http.post<Campaign>(this.root + '/benchmarks/' + id + '/launch', null)); }
  private get<T>(path: string) { return firstValueFrom(this.http.get<T>(this.root + path)); }
}
