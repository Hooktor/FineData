import { Component, inject, signal, OnInit, OnDestroy } from '@angular/core';
import { DatePipe } from '@angular/common';
import { RouterLink } from '@angular/router';
import { Api, Source, Status, active, message, engineLabels } from './api';
import { Icon } from './icon';

export const statusLabel: Record<Status,string> = { CONNECTED:'Connectée', FAILED:'En échec', UNTESTED:'Non testée', TESTING:'Test en cours' };

@Component({selector:'fd-source-list', imports:[Icon,RouterLink,DatePipe], templateUrl:'source-list.html'})
export class SourceList implements OnInit, OnDestroy {
  private api = inject(Api);
  private revision = 0;
  private delay?: ReturnType<typeof setTimeout>;
  private stopped = false;
  readonly items = signal<Source[]>([]);
  readonly loading = signal(true);
  readonly error = signal('');
  readonly notice = signal('');
  readonly total = signal(0);
  activeId = signal('');
  page = 0;
  size = 15;
  search = '';
  status: '' | Status = '';
  engine = '';
  readonly engineLabels = engineLabels;
  readonly engines = Object.entries(engineLabels);
  readonly statusLabel = statusLabel;
  readonly filters: {value: '' | Status;label:string}[] = [
    {value:'',label:'Toutes'},{value:'CONNECTED',label:'Connectées'},{value:'FAILED',label:'En échec'},
    {value:'UNTESTED',label:'Non testées'},
  ];

  ngOnInit() { void this.load(); }
  ngOnDestroy() { this.stopped = true; clearTimeout(this.delay); }

  async load() {
    const revision = ++this.revision;
    this.loading.set(true);
    this.error.set('');
    try {
      const result = await this.api.list(this.search, this.status, this.page, this.size, this.engine);
      if (revision !== this.revision || this.stopped) return;
      if (!result.items.length && this.page > 0) {
        this.page--;
        await this.load();
        return;
      }
      this.items.set(result.items);
      this.total.set(result.total);
    } catch (error: unknown) {
      if (revision === this.revision) this.error.set(message(error));
    } finally {
      if (revision === this.revision) this.loading.set(false);
    }
  }
  query(value: string) {
    this.search = value;
    this.page = 0;
    clearTimeout(this.delay);
    this.delay = setTimeout(() => void this.load(), 220);
  }
  filter(value: '' | Status) { this.status = value; this.page = 0; void this.load(); }
  go(page: number) { this.page = page; void this.load(); }
  filterEngine(value: string) { this.engine = value; this.go(0); }
  clear() { this.search = ''; this.engine = ''; this.filter(''); }
  async retest(source: Source) {
    this.activeId.set(source.id);
    this.notice.set('');
    try {
      let test = await this.api.retest(source.id);
      await this.load();
      const end = Date.now() + 150_000;
      while (active(test) && !this.stopped && Date.now() < end) {
        await new Promise(resolve => setTimeout(resolve, 450));
        test = await this.api.diagnostic(test.id);
      }
      if (this.stopped) return;
      this.notice.set(test.status === 'SUCCEEDED' ? 'Connexion vérifiée.' : test.error?.detail ?? 'Diagnostic en cours.');
      await this.load();
    } catch (error: unknown) {
      this.notice.set(message(error));
    } finally {
      this.activeId.set('');
    }
  }
  async remove(source: Source) {
    if (!confirm('Supprimer la configuration de « ' + source.name + ' » ?')) return;
    try {
      await this.api.delete(source.id);
      this.notice.set('Source supprimée.');
      await this.load();
    } catch (error: unknown) {
      this.notice.set(message(error));
    }
  }
}
