import { DatePipe } from '@angular/common';
import { Component, OnDestroy, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { message } from './api';
import { bytes, duration, magnitude } from './benchmark-api';
import { CatalogApi, Dataset } from './catalog-api';
import { Delta, IcebergApi, IcebergFile, IcebergOperation, IcebergPartitionInfo, IcebergTable, Metadata, Preview, Snapshot } from './iceberg-api';
import { Policy, policyLabels } from './storage-api';

@Component({selector: 'fd-iceberg-list', imports: [RouterLink, DatePipe], templateUrl: 'iceberg-list.html'})
export class IcebergList implements OnInit {
  private readonly api = inject(IcebergApi);
  readonly data = signal<IcebergTable[] | null>(null);
  readonly error = signal('');
  async ngOnInit() {
    try { this.data.set(await this.api.tables()); }
    catch (error) { this.error.set(message(error)); }
  }
}

@Component({selector: 'fd-iceberg-detail', imports: [FormsModule, RouterLink, DatePipe], templateUrl: 'iceberg-detail.html'})
export class IcebergDetail implements OnInit {
  private readonly api = inject(IcebergApi);
  private readonly hive = inject(CatalogApi);
  private readonly router = inject(Router);
  readonly id = inject(ActivatedRoute).snapshot.paramMap.get('id') ?? '';
  readonly data = signal<Metadata | null>(null);
  readonly tab = signal('Overview');
  readonly history = signal<Snapshot[] | null>(null);
  readonly files = signal<IcebergFile[] | null>(null);
  readonly partitions = signal<IcebergPartitionInfo[] | null>(null);
  readonly stage = signal<Dataset[] | null>(null);
  readonly preview = signal<Preview | null>(null);
  readonly delta = signal<Delta | null>(null);
  readonly busy = signal(false);
  readonly submitting = signal(false);
  readonly error = signal('');
  readonly tabs = ['Overview', 'Schema', 'Partitions', 'Files', 'Snapshots'];
  readonly types = ['VARCHAR', 'BIGINT', 'BOOLEAN', 'DATE', 'DECIMAL'];
  readonly bytes = bytes;
  readonly magnitude = magnitude;
  readonly transformNames = {IDENTITY: 'Identité', DAY: 'Jour', MONTH: 'Mois'};
  selectedJob = '';
  selectedSnapshot = '';
  previous = '';
  next = '';
  at = '';
  columnName = '';
  columnType = 'VARCHAR';
  private request = 0;
  private key = crypto.randomUUID();

  async ngOnInit() {
    try { this.data.set(await this.api.table(this.id)); }
    catch (error) { this.error.set(message(error)); }
  }

  async open(tab: string) {
    this.tab.set(tab);
    if (tab === 'Partitions' && this.data()?.table.partition && !this.partitions()) {
      await this.load(async () => this.partitions.set(await this.api.partitions(this.id)));
    }
    if (tab === 'Files' && !this.files()) await this.load(async () => this.files.set(await this.api.files(this.id)));
    if (tab === 'Snapshots' && !this.history()) await this.load(async () => {
      const history = await this.api.snapshots(this.id);
      this.history.set(history);
      this.previous = history.at(-1)?.snapshot_id ?? '';
      this.next = history[0]?.snapshot_id ?? '';
    });
  }

  partitionValue(key: string) {
    try {
      const value: unknown = Object.values(JSON.parse(key) as Record<string, unknown>)[0];
      const transform = this.data()?.table.partition?.transform;
      if (typeof value === 'number' && Number.isInteger(value)) {
        if (transform === 'MONTH') {
          const year = String(1970 + Math.floor(value / 12)).padStart(4, '0');
          const month = String((value % 12 + 12) % 12 + 1).padStart(2, '0');
          return year + '-' + month;
        }
        if (transform === 'DAY') {
          const date = new Date(value * 86_400_000);
          if (Number.isFinite(date.valueOf())) return date.toISOString().split('T')[0];
        }
      }
      return value === null ? 'NULL' : String(value ?? key);
    } catch {
      return key;
    }
  }

  policy(value: string) { return policyLabels[value as Policy] ?? value; }
  changed() { this.key = crypto.randomUUID(); }
  validColumn() { return /^[a-z][a-z0-9_]{0,62}$/.test(this.columnName); }
  async jobs() {
    if (this.stage()) return;
    await this.load(async () => this.stage.set((await this.hive.datasets({page: 0, size: 100, q: '', format: 'PARQUET', published: true})).items
      .filter(item => item.id !== this.data()?.table.source_job)));
  }

  showPreview(snapshot?: string, at?: string) {
    const request = ++this.request;
    this.preview.set(null);
    return this.load(async () => {
      const preview = await this.api.preview(this.id, snapshot, at);
      if (request === this.request) this.preview.set(preview);
    });
  }
  previewAt() {
    const time = new Date(this.at);
    if (Number.isFinite(time.valueOf())) void this.showPreview(undefined, time.toISOString());
  }
  compare() {
    this.delta.set(null);
    return this.load(async () => this.delta.set(await this.api.compare(this.id, this.previous, this.next)));
  }
  append() {
    if (this.selectedJob) return this.submit(() => this.api.append(this.id, this.selectedJob, this.key));
    return Promise.resolve();
  }
  evolve() {
    if (this.validColumn()) return this.submit(() => this.api.evolve(this.id, this.columnName, this.columnType, this.key));
    return Promise.resolve();
  }

  private async submit(action: () => Promise<IcebergOperation>) {
    if (this.submitting()) return;
    this.submitting.set(true);
    this.error.set('');
    try {
      const item = await action();
      await this.router.navigate(['/catalog/iceberg/operations', item.id]);
    } catch (error) { this.error.set(message(error)); }
    finally { this.submitting.set(false); }
  }

  private async load(action: () => Promise<void>) {
    this.busy.set(true);
    this.error.set('');
    try { await action(); }
    catch (error) { this.error.set(message(error)); }
    finally { this.busy.set(false); }
  }
}

@Component({selector: 'fd-iceberg-operation', imports: [RouterLink], templateUrl: 'iceberg-operation.html'})
export class IcebergOperationPage implements OnInit, OnDestroy {
  private readonly api = inject(IcebergApi);
  readonly id = inject(ActivatedRoute).snapshot.paramMap.get('id') ?? '';
  readonly data = signal<IcebergOperation | null>(null);
  readonly error = signal('');
  readonly duration = duration;
  readonly labels = {PENDING: 'En attente', RUNNING: 'En cours', FAILED: 'Échec',
    COMPLETED: 'Terminé', UNCERTAIN: 'À vérifier'};
  readonly titles = {CREATE: 'Création de la table', APPEND: 'Ajout du lot', ADD_COLUMN: 'Ajout de la colonne'};
  private timer?: ReturnType<typeof setTimeout>;
  private closed = false;
  ngOnInit() { void this.load(); }
  ngOnDestroy() { this.closed = true; clearTimeout(this.timer); }
  async load() {
    clearTimeout(this.timer);
    try {
      const op = await this.api.operation(this.id);
      if (this.closed) return;
      this.error.set('');
      this.data.set(op);
      if (['PENDING', 'RUNNING', 'UNCERTAIN'].includes(op.state)) {
        this.timer = setTimeout(() => void this.load(), op.state === 'UNCERTAIN' ? 5000 : 1200);
      }
    } catch (error) { if (!this.closed) this.error.set(message(error)); }
  }
}
