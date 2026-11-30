import { DatePipe } from '@angular/common';
import { Component, OnDestroy, OnInit, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { message } from './api';
import { BenchmarkApi, Campaign, Comparison, ReferenceQuery, Run, ScenarioSummary, benchmarkStates,
  bytes, duration, magnitude, referenceLabels, sqlModeLabel } from './benchmark-api';

type Chart = 'storage' | 'ingestion' | 'query' | 'throughput';
const chartKeys = {storage: 'storage.original_bytes', ingestion: 'ingestion.duration_ms', throughput: 'ingestion.rows_per_second'};
const chartLabels: Record<Chart, string> = {storage: 'Taille originale', ingestion: 'Durée d’ingestion',
  query: 'Temps de requête', throughput: 'Débit'};
const factorLabels = {FORMAT: 'Format', CODEC: 'Codec', PARTITION: 'Partitionnement', BATCH_SIZE: 'Taille de batch'};
const deltaMetrics: Record<string, string> = {
  'storage.original_bytes': 'Taille originale', 'storage.total_bytes': 'Espace total',
  'ingestion.duration_ms': 'Durée d’ingestion', 'ingestion.rows_per_second': 'Débit',
};

@Component({selector: 'fd-benchmark-results', imports: [RouterLink, DatePipe, FormsModule], templateUrl: 'benchmark-results.html'})
export class BenchmarkResults implements OnInit, OnDestroy {
  readonly api = inject(BenchmarkApi);
  readonly id = inject(ActivatedRoute).snapshot.paramMap.get('id') ?? '';
  readonly campaign = signal<Campaign | null>(null);
  readonly comparison = signal<Comparison | null>(null);
  readonly runs = signal<Run[]>([]);
  readonly error = signal('');
  readonly launching = signal(false);
  readonly chart = signal<Chart>('storage');
  readonly query = signal<ReferenceQuery>('COUNT');
  readonly timing = signal<'duration_ms' | 'elapsed_time_ms'>('duration_ms');
  readonly sqlMode = signal('PARQUET_NATIVE');
  readonly scenario = signal<number | null>(null);
  readonly selectedRaw = signal<number | null>(null);
  readonly states = benchmarkStates;
  readonly bytes = bytes;
  readonly duration = duration;
  readonly magnitude = magnitude;
  readonly modes = sqlModeLabel;
  readonly referenceLabels = referenceLabels;
  readonly chartLabels = chartLabels;
  readonly chartOptions = Object.keys(chartLabels) as Chart[];
  readonly factors = factorLabels;
  readonly metrics = deltaMetrics;
  readonly chartKey = computed(() => this.chart() === 'query'
    ? 'sql.' + this.query() + '.' + this.timing() : chartKeys[this.chart() as Exclude<Chart, 'query'>]);
  readonly measured = computed(() => (this.comparison()?.scenarios ?? [])
    .filter(item => (this.chart() !== 'query' || item.sql_mode === this.sqlMode()) && item.metrics[this.chartKey()] !== undefined));
  readonly selectedInChart = computed(() => this.measured().some(item => item.scenario_index === this.scenario()));
  readonly max = computed(() => Math.max(1, ...this.measured().map(item => item.metrics[this.chartKey()]!.median)));
  readonly raw = computed(() => this.runs().filter(row => this.scenario() === null || row.scenario_index === this.scenario()));
  readonly selected = computed(() => this.raw().find(row => row.ordinal === this.selectedRaw()));
  private timer?: ReturnType<typeof setTimeout>;
  private closed = false;

  ngOnInit() { void this.refresh(); }
  ngOnDestroy() { this.closed = true; clearTimeout(this.timer); }

  async refresh() {
    clearTimeout(this.timer);
    this.error.set('');
    try {
      const current = await this.api.campaign(this.id);
      if (this.closed) return;
      if (!this.campaign()) this.query.set(current.request.queries[0]);
      this.campaign.set(current);
      const [runs, comparison] = await Promise.all([this.api.results(this.id), this.api.compare(this.id)]);
      if (this.closed) return;
      this.runs.set(runs);
      this.comparison.set(comparison);
      if (this.isActive(current)) this.timer = setTimeout(() => void this.refresh(), 2400);
    } catch (error) { if (!this.closed) this.error.set(message(error)); }
  }

  async launch() {
    this.launching.set(true);
    this.error.set('');
    try { await this.api.launch(this.id); await this.refresh(); }
    catch (error) { this.error.set(message(error)); }
    finally { this.launching.set(false); }
  }

  isActive(item: Campaign) { return item.state === 'RUNNING' || item.state === 'PENDING'; }

  format(key: string, value: number) {
    if (key.endsWith('_bytes')) return bytes(value);
    if (key.endsWith('_us')) return duration(value / 1000);
    if (key.endsWith('_ms')) return duration(value);
    if (key.endsWith('_per_second')) return magnitude(value, 0) + ' lignes/s';
    return magnitude(value, 0);
  }

  display(item: ScenarioSummary, key: string) {
    const statistic = item.metrics[key];
    return statistic === undefined ? '—' : this.format(key, statistic.median);
  }

  leader(item: ScenarioSummary) {
    const key = this.chartKey();
    const peers = this.measured();
    if (this.campaign()?.state !== 'COMPLETED' || peers.length < 2 || !peers.every(peer => peer.metrics[key]?.n === this.campaign()?.request.repetitions)) {
      return false;
    }
    const candidate = item.metrics[key]!.median;
    return peers.every(peer => this.chart() === 'throughput' ? candidate >= peer.metrics[key]!.median : candidate <= peer.metrics[key]!.median);
  }

  jumpTo(id: string) {
    const target = document.getElementById(id);
    target?.focus({preventScroll: true});
    target?.scrollIntoView({block: 'start'});
  }

  showScenario(value: number | null) { this.scenario.set(value); this.selectedRaw.set(null); }

  pairMetrics(factor: keyof typeof factorLabels) {
    const common = Object.keys(deltaMetrics);
    if (factor === 'FORMAT') return common;
    return [...common, 'sql.' + this.query() + '.' + this.timing()];
  }

  labelFor(key: string) { return deltaMetrics[key] ?? this.referenceLabels[this.query()]; }
}
