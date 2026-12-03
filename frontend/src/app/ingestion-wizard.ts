import { Component, OnDestroy, OnInit, inject, signal } from '@angular/core';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { FormsModule } from '@angular/forms';
import { Api, Column, Source, Table, message } from './api';
import { Icon } from './icon';
import { IcebergApi, Transform } from './iceberg-api';
import { Compression, ExportRequest, Format, Policy, ProtectedPreview, StorageApi, policyLabels } from './storage-api';

const policies = (Object.keys(policyLabels) as Policy[]).map(value => ({ value, label: policyLabels[value] }));

@Component({
  selector: 'fd-ingestion-wizard', standalone: true, imports: [FormsModule, RouterLink, Icon],
  templateUrl: 'ingestion-wizard.html',
})
export class IngestionWizard implements OnInit, OnDestroy {
  private readonly api = inject(Api);
  private readonly storage = inject(StorageApi);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly iceberg = inject(IcebergApi);
  readonly icebergEnabled = signal(false);
  tableFormat: 'HIVE' | 'ICEBERG' = 'HIVE';
  partitionTransform: Transform | '' = '';
  partitionColumn = '';
  private key = crypto.randomUUID();
  private closed = false;
  private previewVersion = 0;
  readonly steps = ['Source', 'Colonnes et protection', 'Stockage', 'Performance et partitions', 'Vérification'];
  readonly step = signal(0);
  readonly source = signal<Source | undefined>(undefined);
  readonly table = signal<Table | undefined>(undefined);
  readonly columns = signal<Column[]>([]);
  readonly selections = signal<Record<string, Policy>>({});
  readonly preview = signal<ProtectedPreview | undefined>(undefined);
  readonly loading = signal(true);
  readonly previewing = signal(false);
  readonly submitting = signal(false);
  readonly error = signal('');
  readonly sourceId = this.route.snapshot.paramMap.get('source') ?? '';
  readonly tableId = this.route.snapshot.paramMap.get('table') ?? '';
  destination = '';
  format: Format = 'PARQUET';
  compression: Compression = 'SNAPPY';
  batch = 500;
  fetch = 500;
  partitions: string[] = [];

  async ngOnInit() {
    void this.iceberg.available().then(enabled => this.icebergEnabled.set(enabled)).catch(() => {});
    try {
      const [source, table, columns] = await Promise.all([
        this.api.source(this.sourceId), this.api.table(this.sourceId, this.tableId),
        this.api.columns(this.sourceId, this.tableId),
      ]);
      if (this.closed) return;
      this.source.set(source);
      this.table.set(table);
      this.columns.set(columns);
      this.selections.set(Object.fromEntries(columns.map(column => [column.name, 'NONE' as const])));
      this.destination = table.name.toLowerCase().replace(/[^a-z0-9_-]/g, '-').replace(/^[^a-z]+/, '').slice(0, 63);
    } catch (error) { this.error.set(message(error)); }
    finally { this.loading.set(false); }
  }

  ngOnDestroy() { this.closed = true; this.previewVersion++; }

  options(column: Column) {
    const key = this.table()?.primary_key.includes(column.name);
    return policies.filter(policy => {
      if (key) return policy.value === 'NONE' || policy.value === 'HASH';
      return !(['FULL_MASK', 'PARTIAL_MASK'].includes(policy.value)
        && ![1, 12, -1, -15, -9, -16, 2005, 2011].includes(column.jdbc_type));
    });
  }

  changePolicy(name: string, policy: Policy) {
    this.selections.update(value => ({ ...value, [name]: policy }));
    this.partitions = this.partitions.filter(name => this.partitionEligible().some(column => column.name === name));
    if (this.partitionColumn === name && policy !== 'NONE') this.partitionColumn = '';
    this.preview.set(undefined);
    this.previewing.set(false);
    this.previewVersion++;
    this.changeRequest();
  }

  changeRequest() { this.key = crypto.randomUUID(); this.error.set(''); }
  setFormat(format: Format) { this.format = format; this.compression = format === 'PARQUET' ? 'SNAPPY' : 'UNCOMPRESSED'; this.changeRequest(); }
  setTableFormat(format: 'HIVE' | 'ICEBERG') {
    this.tableFormat = format;
    this.partitions = [];
    if (format === 'ICEBERG') this.setFormat('PARQUET');
    this.changeRequest();
  }
  setTransform(transform: Transform | '') {
    this.partitionTransform = transform;
    this.partitionColumn = '';
    this.changeRequest();
  }
  icebergPartitionColumns() {
    return this.columns().filter(column => this.selections()[column.name] === 'NONE'
      && (this.partitionTransform === 'IDENTITY' || [91, 93].includes(column.jdbc_type)));
  }
  codecs(): Compression[] { return this.format === 'PARQUET' ? ['UNCOMPRESSED', 'SNAPPY', 'ZSTD'] : ['UNCOMPRESSED', 'GZIP']; }
  partitionEligible() {
    return this.columns().filter(column => this.selections()[column.name] === 'HASH'
      || (column.jdbc_type === 91 && this.selections()[column.name] === 'NONE'));
  }

  togglePartition(name: string, checked: boolean) {
    this.partitions = checked ? [...this.partitions, name] : this.partitions.filter(value => value !== name);
    this.changeRequest();
  }

  selected() { return this.columns().filter(column => this.selections()[column.name] !== 'EXCLUDE'); }
  protectedCount() { return this.columns().filter(column => this.selections()[column.name] !== 'NONE').length; }
  policyLabel(policy: Policy) { return policyLabels[policy]; }
  validStorage() { return /^[a-z][a-z0-9_-]{0,62}$/.test(this.destination); }
  validSize(value: number) { return Number.isInteger(value) && value >= 1 && value <= 5000; }
  validPerformance() {
    return this.validSize(this.batch) && this.validSize(this.fetch)
      && (this.tableFormat === 'ICEBERG'
        ? !this.partitionTransform || this.icebergPartitionColumns().some(column => column.name === this.partitionColumn)
        : this.partitions.length < this.selected().length);
  }

  canContinue() {
    switch (this.step()) {
      case 1: return this.selected().length > 0;
      case 2: return this.validStorage();
      case 3: return this.validPerformance();
      default: return true;
    }
  }

  move(step: number) {
    if (step > this.step() && !this.canContinue()) return;
    this.error.set('');
    this.step.set(step);
    requestAnimationFrame(() => document.getElementById('wizard-step-title')?.focus());
  }

  async showPreview() {
    const version = ++this.previewVersion;
    this.previewing.set(true);
    this.error.set('');
    try {
      const request = this.request();
      const result = await this.storage.preview({ ...request, partition_by: [],
        destination: this.validStorage() ? this.destination : 'apercu' });
      if (version === this.previewVersion) this.preview.set(result);
    } catch (error) {
      if (version === this.previewVersion) this.error.set(message(error));
    } finally { if (version === this.previewVersion) this.previewing.set(false); }
  }

  async launch() {
    if (this.submitting() || !this.validStorage() || !this.validPerformance()) return;
    this.submitting.set(true);
    this.error.set('');
    try {
      if (this.tableFormat === 'ICEBERG') {
        const partition = this.partitionTransform ? {transform: this.partitionTransform, column: this.partitionColumn} : null;
        const result = await this.iceberg.create(this.destination, this.request(), partition, this.key);
        if (!this.closed) await this.router.navigate(['/catalog/iceberg/operations', result.id]);
      } else {
        const job = await this.storage.submit(this.request(), this.key);
        if (!this.closed) await this.router.navigate(['/storage/jobs', job.id]);
      }
    } catch (error) { if (!this.closed) this.error.set(message(error)); }
    finally { this.submitting.set(false); }
  }

  private request(): ExportRequest {
    return {
      source_id: this.sourceId, table_id: this.tableId,
      columns: this.columns().map(column => ({ name: column.name, policy: this.selections()[column.name] })),
      destination: this.destination, format: this.format, compression: this.compression,
      partition_by: this.partitions, batch_size: this.batch, fetch_size: this.fetch,
    };
  }
}
