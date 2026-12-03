import { DatePipe, DecimalPipe, registerLocaleData } from '@angular/common';
import localeFr from '@angular/common/locales/fr';
import { Component, LOCALE_ID, OnDestroy, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { HttpErrorResponse } from '@angular/common/http';
import { message, Page } from './api';
import { IcebergApi } from './iceberg-api';
import { Icon } from './icon';
import { CatalogApi, CatalogObject, Dataset, PublicationState, publicationLabels } from './catalog-api';
import { Policy, policyLabels } from './storage-api';

registerLocaleData(localeFr);
const french = { provide: LOCALE_ID, useValue: 'fr' };
export function publicationTone(state: PublicationState) {
  return { PUBLISHED: 'COMPLETED', FAILED: 'FAILED', PUBLISHING: 'RUNNING', PENDING: 'PENDING' }[state];
}

@Component({
  selector: 'fd-catalog-list', imports: [DecimalPipe, FormsModule, RouterLink, Icon],
  providers: [french], templateUrl: 'catalog-list.html',
})
export class CatalogList implements OnInit, OnDestroy {
  private readonly api = inject(CatalogApi);
  private readonly route = inject(ActivatedRoute);
  private tick?: ReturnType<typeof setTimeout>;
  private generation = 0;
  private readonly iceberg = inject(IcebergApi);
  readonly icebergEnabled = signal(false);
  readonly catalogMode = this.route.snapshot.data['catalog'] === true;
  readonly data = signal<Page<Dataset> | undefined>(undefined);
  readonly busy = signal(false);
  readonly error = signal('');
  readonly labels = publicationLabels;
  readonly tone = publicationTone;
  readonly tree = signal<{catalog: string; schemas: string[]}[]>([]);
  q = '';
  format = '';
  visibility = 'all';
  private applied = { q: '', format: '', published: false };

  async ngOnInit() {
    void this.load();
    if (this.catalogMode) {
      void this.iceberg.available().then(enabled => this.icebergEnabled.set(enabled)).catch(() => {});
      try {
        const nodes = await this.api.namespaces();
        this.tree.set(await Promise.all(nodes.map(async node =>
          ({ catalog: node.name, schemas: (await this.api.schemas(node.name)).map(schema => schema.name) }))));
      } catch (error) { this.error.set(message(error)); }
    }
  }

  ngOnDestroy() { this.generation++; clearTimeout(this.tick); }

  apply() {
    this.applied = { q: this.q.trim(), format: this.format, published: this.visibility === 'published' };
    void this.load();
  }

  async load(page = 0, quiet = false) {
    clearTimeout(this.tick);
    const generation = ++this.generation;
    if (!quiet) this.busy.set(true);
    try {
      const values = { page, size: 25, q: this.applied.q, format: this.applied.format };
      const data = await this.api.datasets(this.catalogMode ? values : { ...values, published: this.applied.published }, this.catalogMode);
      if (generation !== this.generation) return;
      this.data.set(data);
      this.error.set('');
      if (!this.catalogMode && data.items.some(item => item.state === 'PENDING' || item.state === 'PUBLISHING')) {
        this.tick = setTimeout(() => void this.load(page, true), 1800);
      }
    } catch (error) { if (generation === this.generation) this.error.set(message(error)); }
    finally { if (generation === this.generation) this.busy.set(false); }
  }
}

@Component({
  selector: 'fd-dataset', imports: [DatePipe, DecimalPipe, FormsModule, RouterLink, Icon],
  providers: [french], templateUrl: 'dataset.html',
})
export class DatasetDetails implements OnInit, OnDestroy {
  private readonly api = inject(CatalogApi);
  private readonly route = inject(ActivatedRoute);
  private tick?: ReturnType<typeof setTimeout>;
  private closed = false;
  private fileRequest = 0;
  readonly id = this.route.snapshot.paramMap.get('id') ?? '';
  readonly fromCatalog = this.route.snapshot.data['catalog'] === true;
  readonly data = signal<Dataset | undefined>(undefined);
  readonly tab = signal('Overview');
  readonly partitions = signal<string[]>([]);
  readonly files = signal<CatalogObject[]>([]);
  readonly busy = signal(true);
  readonly fileBusy = signal(false);
  readonly publishing = signal(false);
  readonly error = signal('');
  readonly missing = signal(false);
  readonly labels = publicationLabels;
  readonly tone = publicationTone;
  readonly tabs = ['Overview', 'Schema', 'Partitions', 'Files'];
  prefix = '';
  page = 0;

  ngOnInit() { void this.load(); }
  ngOnDestroy() { this.closed = true; this.fileRequest++; clearTimeout(this.tick); }
  policy(value: string) { return policyLabels[value as Policy] ?? value; }

  async load() {
    clearTimeout(this.tick);
    try {
      const dataset = await this.api.dataset(this.id);
      if (this.closed) return;
      this.data.set(dataset);
      this.missing.set(false);
      this.error.set('');
      if (dataset.state === 'PENDING' || dataset.state === 'PUBLISHING') this.tick = setTimeout(() => void this.load(), 1500);
      if (dataset.state === 'PUBLISHED' && this.tab() !== 'Overview' && this.tab() !== 'Schema') await this.open(this.tab());
    } catch (error) {
      if (this.closed) return;
      this.missing.set(error instanceof HttpErrorResponse && error.status === 404);
      this.error.set(message(error));
    } finally { if (!this.closed) this.busy.set(false); }
  }

  async publish() {
    this.publishing.set(true);
    try {
      await this.api.publish(this.id);
      if (!this.closed) await this.load();
    } catch (error) { if (!this.closed) this.error.set(message(error)); }
    finally { if (!this.closed) this.publishing.set(false); }
  }

  async open(tab: string) {
    this.tab.set(tab);
    if (this.data()?.state !== 'PUBLISHED' || !['Partitions','Files'].includes(tab)) return;
    this.fileBusy.set(true);
    try {
      this.partitions.set(await this.api.partitions(this.id));
      if (tab === 'Files') await this.loadFiles(0);
    } catch (error) { this.error.set(message(error)); }
    finally { this.fileBusy.set(false); }
  }

  async loadFiles(page: number) {
    const turn = ++this.fileRequest;
    this.fileBusy.set(true);
    try {
      const result = await this.api.files(this.id, this.prefix, page);
      if (turn !== this.fileRequest) return;
      this.page = page;
      this.files.set(result);
    } catch (error) { if (turn === this.fileRequest) this.error.set(message(error)); }
    finally { if (turn === this.fileRequest) this.fileBusy.set(false); }
  }

  browse(prefix: string) { this.prefix = prefix + '/'; void this.open('Files'); }
}
