import { DatePipe } from '@angular/common';
import { Component, OnInit, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Api, Page, message } from './api';
import { BenchmarkApi, Campaign, DashboardSummary, benchmarkStates, bytes, duration, magnitude } from './benchmark-api';

@Component({
  selector: 'fd-benchmark-overview', imports: [RouterLink, DatePipe], templateUrl: 'benchmark-overview.html',
})
export class BenchmarkOverview implements OnInit {
  private readonly api = inject(BenchmarkApi);
  private readonly sources = inject(Api);
  readonly data = signal<Page<Campaign> | null>(null);
  readonly names = signal<Record<string, string>>({});
  readonly error = signal('');
  readonly loading = signal(true);
  readonly states = benchmarkStates;
  readonly duration = duration;
  ngOnInit() { void this.load(0); }
  async load(page: number) {
    this.loading.set(true);
    this.error.set('');
    try {
      const data = await this.api.history(page);
      this.data.set(data);
      await Promise.all(data.items.map(async ({request}) => {
        if (this.names()[request.table_id]) return;
        try {
          const [source, table] = await Promise.all([this.sources.source(request.source_id), this.sources.table(request.source_id, request.table_id)]);
          this.names.update(names => ({...names, [request.table_id]: source.name + ' · ' + table.schema + '.' + table.name}));
        } catch {
          this.names.update(names => ({...names, [request.table_id]: 'Métadonnées de la source indisponibles'}));
        }
      }));
    } catch (error) { this.error.set(message(error)); }
    finally { this.loading.set(false); }
  }
  elapsed(item: Campaign) {
    return item.started_at && item.finished_at ? this.duration(Date.parse(item.finished_at) - Date.parse(item.started_at)) : '—';
  }
}

@Component({selector: 'fd-dashboard', imports: [RouterLink, DatePipe], templateUrl: 'dashboard.html'})
export class Dashboard implements OnInit {
  private readonly api = inject(BenchmarkApi);
  readonly data = signal<DashboardSummary | null>(null);
  readonly error = signal('');
  readonly states = benchmarkStates;
  readonly bytes = bytes;
  readonly magnitude = magnitude;
  async ngOnInit() {
    try { this.data.set(await this.api.dashboard()); }
    catch (error) { this.error.set(message(error)); }
  }
}
