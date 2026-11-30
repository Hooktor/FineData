import { Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { Api, Column, Source, Table, message } from './api';
import { BenchmarkApi, BenchmarkRequest, ReferenceQuery, Scenario, referenceLabels } from './benchmark-api';
import { Compression, Policy, policyLabels } from './storage-api';

const presets: {label: string; format: Scenario['format']; compression: Compression; partition: boolean}[] = [
  {label: 'CSV brut', format: 'CSV', compression: 'UNCOMPRESSED', partition: false},
  {label: 'CSV GZIP', format: 'CSV', compression: 'GZIP', partition: false},
  {label: 'Parquet brut', format: 'PARQUET', compression: 'UNCOMPRESSED', partition: false},
  {label: 'Parquet Snappy', format: 'PARQUET', compression: 'SNAPPY', partition: false},
  {label: 'Parquet ZSTD', format: 'PARQUET', compression: 'ZSTD', partition: false},
  {label: 'Parquet Snappy partitionné', format: 'PARQUET', compression: 'SNAPPY', partition: true},
  {label: 'Parquet ZSTD partitionné', format: 'PARQUET', compression: 'ZSTD', partition: true},
];

@Component({
  selector: 'fd-benchmark-editor', imports: [FormsModule, RouterLink], templateUrl: 'benchmark-editor.html',
})
export class BenchmarkEditor implements OnInit {
  private readonly api = inject(Api);
  private readonly benchmarks = inject(BenchmarkApi);
  private readonly router = inject(Router);
  private version = 0;
  private saved?: {id: string; signature: string};
  readonly sources = signal<Source[]>([]);
  readonly schemas = signal<string[]>([]);
  readonly tables = signal<Table[]>([]);
  readonly columns = signal<Column[]>([]);
  readonly error = signal('');
  readonly busy = signal(false);
  readonly loading = signal(false);
  readonly presets = presets;
  readonly sizes = [1000, 5000, 10000, 50000];
  readonly policyLabels = policyLabels;
  readonly queryLabels = referenceLabels;
  readonly queryOptions = Object.keys(referenceLabels) as ReferenceQuery[];
  scenarios: Scenario[] = [];
  policies: Record<string, Policy> = {};
  queries: ReferenceQuery[] = ['COUNT'];
  projection: string[] = [];
  name = '';
  source = '';
  schema = '';
  table = '';
  tableSearch = '';
  moreTables = false;
  tablePage = 0;
  amount = '';
  status = '';
  date = '';
  start = '';
  end = '';
  warmup = 1;
  repetitions = 3;
  fetchSize = 1000;

  async ngOnInit() {
    await this.load(async version => {
      const list = await this.api.list('', '', 0, 100);
      if (this.version === version) this.sources.set(list.items);
    });
  }

  async changeSource(source: string) {
    this.source = source;
    this.schemas.set([]);
    this.schema = '';
    this.tables.set([]);
    this.resetTable();
    if (!source) { this.version++; this.loading.set(false); return; }
    await this.load(async version => {
      const schemas = await this.api.schemas(source);
      if (version !== this.version) return;
      this.schemas.set(schemas);
      if (schemas.length === 1) await this.changeSchema(schemas[0]);
    });
  }

  changeSchema(schema: string) {
    this.schema = schema;
    this.tableSearch = '';
    return this.loadTables(0);
  }

  async loadTables(page: number) {
    this.tables.set([]);
    this.resetTable();
    this.moreTables = false;
    this.tablePage = page;
    if (!this.schema) { this.version++; this.loading.set(false); return; }
    await this.load(async version => {
      const result = await this.api.tables(this.source, this.schema, this.tableSearch, page);
      if (version !== this.version) return;
      this.tables.set(result.items);
      this.moreTables = result.size * (page + 1) < result.total;
    });
  }

  async changeTable(table: string) {
    this.resetTable();
    this.table = table;
    if (!table) { this.version++; this.loading.set(false); return; }
    await this.load(async version => {
      const columns = await this.api.columns(this.source, table);
      if (this.version !== version) return;
      this.columns.set(columns);
      this.policies = Object.fromEntries(columns.map(column => [column.name, 'NONE']));
      this.amount = this.amountColumns().find(column => /amount/i.test(column.name))?.name ?? '';
      this.status = this.availableColumns().find(column => /status/i.test(column.name))?.name ?? '';
      this.date = this.dateColumns()[0]?.name ?? '';
    });
  }

  private resetTable() {
    this.table = '';
    this.columns.set([]);
    this.policies = {};
    this.projection = [];
    this.amount = '';
    this.status = '';
    this.date = '';
    for (const scenario of this.scenarios) scenario.partition_by = [];
  }

  optionPolicies(column: Column): Policy[] {
    const keys = this.tables().find(table => table.id === this.table)?.primary_key ?? [];
    return (Object.keys(policyLabels) as Policy[]).filter(policy => keys.includes(column.name)
      ? policy === 'NONE' || policy === 'HASH'
      : !['FULL_MASK', 'PARTIAL_MASK'].includes(policy) || [1, 12, -1, -15, -9, -16, 2005, 2011].includes(column.jdbc_type));
  }

  setPolicy(column: string, policy: Policy) {
    this.policies[column] = policy;
    if (policy !== 'NONE') {
      if (this.amount === column) this.amount = '';
      if (this.date === column) this.date = '';
      for (const scenario of this.scenarios) scenario.partition_by = scenario.partition_by.filter(name => name !== column);
    }
    if (policy === 'EXCLUDE') {
      if (this.status === column) this.status = '';
      this.toggleProjection(column, false);
    }
  }

  availableColumns() { return this.columns().filter(column => this.policies[column.name] !== 'EXCLUDE'); }
  amountColumns() { return this.columns().filter(column => this.policies[column.name] === 'NONE' && [-6, 4, 5, -5, 2, 3].includes(column.jdbc_type)); }
  dateColumns() { return this.columns().filter(column => this.policies[column.name] === 'NONE' && column.jdbc_type === 91); }

  add(preset: (typeof presets)[number]) {
    if (this.scenarios.length >= 12) return;
    let label = preset.label;
    for (let copy = 2; this.scenarios.some(scenario => scenario.label === label); copy++) label = preset.label + ' ' + copy;
    this.scenarios = [...this.scenarios, {label, format: preset.format, compression: preset.compression,
      partition_by: preset.partition && this.dateColumns().length ? [this.dateColumns()[0].name] : [], batch_size: 1000}];
  }

  remove(index: number) { this.scenarios = this.scenarios.filter((_, current) => current !== index); }
  codecs(scenario: Scenario): Compression[] {
    return scenario.format === 'CSV' ? ['UNCOMPRESSED', 'GZIP'] : ['UNCOMPRESSED', 'SNAPPY', 'ZSTD'];
  }
  toggleQuery(query: ReferenceQuery, checked: boolean) {
    this.queries = checked ? [...this.queries, query] : this.queries.filter(item => item !== query);
  }
  toggleProjection(column: string, checked: boolean) {
    this.projection = checked ? [...this.projection, column] : this.projection.filter(name => name !== column);
  }

  validation() {
    if (!this.name.trim() || !this.table || !this.availableColumns().length) return 'Renseignez le nom, la table et les colonnes à exporter.';
    if (this.scenarios.length < 2) return 'Ajoutez au moins deux configurations.';
    if (this.scenarios.some(item => !item.label.trim()) || new Set(this.scenarios.map(item => item.label.trim())).size !== this.scenarios.length) {
      return 'Donnez un nom distinct à chaque configuration.';
    }
    const signatures = this.scenarios.map(s => JSON.stringify([s.format, s.compression, s.partition_by, s.batch_size]));
    if (new Set(signatures).size !== signatures.length) return 'Au moins un paramètre doit distinguer chaque configuration.';
    if (!this.queries.length || (this.queries.includes('SUM') && !this.amount) || (this.queries.includes('STATUS') && !this.status)
      || (this.queries.includes('PROJECTION') && (!this.projection.length || this.projection.length > 12))) {
      return 'Sélectionnez les requêtes et leurs colonnes de référence.';
    }
    if ((this.queries.includes('PERIOD') || this.queries.includes('PARTITION_FILTER')) && (!this.date || !this.start || !this.end || this.end <= this.start)) {
      return 'Renseignez une colonne DATE et une période avec une fin postérieure au début.';
    }
    if (![0, 1, 2].includes(this.warmup) || ![3, 4, 5, 6].includes(this.repetitions)
      || !Number.isInteger(this.fetchSize) || this.fetchSize < 1 || this.fetchSize > 5000) return 'Vérifiez les paramètres de répétition et la taille de lecture JDBC.';
    return '';
  }

  async launch() {
    if (this.busy() || this.validation()) return;
    this.error.set('');
    this.busy.set(true);
    const request: BenchmarkRequest = {
      name: this.name.trim(), source_id: this.source, table_id: this.table, fetch_size: this.fetchSize,
      columns: this.columns().map(column => ({name: column.name, policy: this.policies[column.name]})),
      scenarios: this.scenarios.map(item => ({...item, label: item.label.trim()})), warmup: this.warmup, repetitions: this.repetitions,
      queries: this.queries, amount_column: this.amount || undefined, status_column: this.status || undefined,
      date_column: this.date || undefined, period_start: this.start || undefined, period_end: this.end || undefined,
      projection: this.projection,
    };
    const signature = JSON.stringify(request);
    try {
      if (this.saved?.signature !== signature) {
        this.saved = {id: (await this.benchmarks.create(request)).id, signature};
      }
      const campaign = await this.benchmarks.launch(this.saved.id);
      await this.router.navigate(['/benchmarks', campaign.id]);
    } catch (error) { this.error.set(message(error)); }
    finally { this.busy.set(false); }
  }

  private async load(action: (version: number) => Promise<void>) {
    const version = ++this.version;
    this.error.set('');
    this.loading.set(true);
    try { await action(version); }
    catch (error) { if (version === this.version) this.error.set(message(error)); }
    finally { if (version === this.version) this.loading.set(false); }
  }
}
