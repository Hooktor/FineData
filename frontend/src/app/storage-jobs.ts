import { DatePipe, DecimalPipe, registerLocaleData } from '@angular/common';
import localeFr from '@angular/common/locales/fr';
import { Component, LOCALE_ID, OnDestroy, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { Api, Page, Source, message } from './api';
import { Icon } from './icon';
import { Job, JobResult, StorageApi, isActive, jobLabels, policyLabels } from './storage-api';

registerLocaleData(localeFr);
const frenchLocale = { provide: LOCALE_ID, useValue: 'fr' };

@Component({
  selector: 'fd-storage-jobs', standalone: true, imports: [DatePipe, DecimalPipe, RouterLink, FormsModule, Icon],
  providers: [frenchLocale],
  templateUrl: 'storage-jobs.html',
})
export class StorageJobs implements OnInit, OnDestroy {
  private readonly api = inject(Api);
  private readonly storage = inject(StorageApi);
  private timer?: ReturnType<typeof setTimeout>;
  private turn = 0;
  private closed = false;
  readonly labels = jobLabels;
  readonly sources = signal<Source[]>([]);
  readonly page = signal<Page<Job> | undefined>(undefined);
  readonly error = signal('');
  search = '';
  status = '';
  source = '';
  format = '';
  applied = { q: '', status: '', source_id: '', format: '' };

  ngOnInit() {
    void this.api.list('', '', 0, 100).then(result => {
      if (!this.closed) this.sources.set(result.items);
    }).catch(() => {});
    void this.load();
  }

  ngOnDestroy() { this.closed = true; this.turn++; clearTimeout(this.timer); }

  apply() {
    this.applied = { q: this.search.trim(), status: this.status, source_id: this.source, format: this.format };
    void this.load();
  }

  filtered() { return Object.values(this.applied).some(Boolean); }

  async load(page = 0) {
    clearTimeout(this.timer);
    const turn = ++this.turn;
    try {
      const data = await this.storage.jobs({ ...this.applied, page, size: 20 });
      if (turn !== this.turn) return;
      this.page.set(data);
      this.error.set('');
      this.timer = setTimeout(() => void this.load(page), data.items.some(isActive) ? 2500 : 8000);
    } catch (error) {
      if (turn === this.turn) this.error.set(message(error));
    }
  }
}

@Component({
  selector: 'fd-storage-job-details', standalone: true, imports: [DatePipe, DecimalPipe, RouterLink, Icon],
  providers: [frenchLocale],
  templateUrl: 'storage-job-details.html',
})
export class StorageJobDetails implements OnInit, OnDestroy {
  private readonly route = inject(ActivatedRoute);
  private readonly storage = inject(StorageApi);
  private readonly id = this.route.snapshot.paramMap.get('id') ?? '';
  private timer?: ReturnType<typeof setTimeout>;
  private closed = false;
  readonly labels = jobLabels;
  readonly policyLabels = policyLabels;
  readonly stageLabels = { PENDING: 'File d’attente', EXTRACTING: 'Extraction, protection et écriture',
    VALIDATING: 'Vérification et publication', COMPLETED: 'Résultat publié', FAILED: 'Exécution interrompue' };
  readonly error = signal('');
  readonly job = signal<Job | undefined>(undefined);
  readonly result = signal<JobResult | undefined>(undefined);

  ngOnInit() { void this.load(); }
  ngOnDestroy() { this.closed = true; clearTimeout(this.timer); }

  async load() {
    clearTimeout(this.timer);
    try {
      const job = await this.storage.job(this.id);
      if (this.closed) return;
      this.job.set(job);
      this.error.set('');
      if (isActive(job)) this.timer = setTimeout(() => void this.load(), 2000);
      if (job.status === 'COMPLETED' && !this.result()) {
        const result = await this.storage.result(job.id);
        if (!this.closed) this.result.set(result);
      }
    } catch (error) {
      if (!this.closed) this.error.set(message(error));
    }
  }
}
