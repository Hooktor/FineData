import { DatePipe, DecimalPipe } from '@angular/common';
import { Component, LOCALE_ID, OnDestroy, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { message, Page } from './api';
import { CatalogApi, Dataset, SavedQuery, SqlResults } from './catalog-api';
import { Icon } from './icon';

const lexical = /--[^\r\n]*|\/\*[\s\S]*?\*\/|'(?:''|[^'])*'|"(?:[^"]|"")*"|\b(?:SELECT|WITH|FROM|WHERE|JOIN|ON|AS|GROUP\s+BY|ORDER\s+BY|HAVING|LIMIT|OFFSET|AND|OR|NOT|NULL|DISTINCT|ASC|DESC|UNION|ALL|VALUES|CASE|WHEN|THEN|ELSE|END|CAST|COUNT|SUM|AVG|MIN|MAX|IS)\b|\b\d+(?:\.\d+)?\b/gi;

@Component({
  selector: 'fd-sql-explorer', imports: [FormsModule, DatePipe, DecimalPipe, RouterLink, Icon],
  providers: [{ provide: LOCALE_ID, useValue: 'fr' }], templateUrl: 'sql-explorer.html',
})
export class SqlExplorer implements OnInit, OnDestroy {
  private readonly api = inject(CatalogApi);
  private readonly route = inject(ActivatedRoute);
  private tick?: ReturnType<typeof setTimeout>;
  private turn = 0;
  private stopped = false;
  readonly datasets = signal<Dataset[]>([]);
  readonly tree = signal<{ catalog: string; schemas: string[] }[]>([]);
  readonly tablePage = signal(0);
  readonly tableTotal = signal(0);
  readonly tokens = signal<{ text: string; kind: string }[]>([]);
  readonly current = signal<SavedQuery | undefined>(undefined);
  readonly output = signal<SqlResults | undefined>(undefined);
  readonly history = signal<Page<SavedQuery> | undefined>(undefined);
  readonly busy = signal(false);
  readonly error = signal('');
  readonly treeError = signal('');
  text = '';
  activeDataset?: Dataset;

  async ngOnInit() {
    void this.loadHistory();
    void this.loadTables();
    const iceberg = this.route.snapshot.queryParamMap.get('iceberg');
    if (iceberg && /^[a-f0-9]{8}-(?:[a-f0-9]{4}-){3}[a-f0-9]{12}$/.test(iceberg)) {
      this.change('SELECT *\nFROM iceberg.finedata_iceberg.it_' + iceberg.replaceAll('-', '') + '\nLIMIT 25');
    }
    try {
      const catalogs = await this.api.namespaces();
      this.tree.set(await Promise.all(catalogs.map(async item =>
        ({ catalog: item.name, schemas: (await this.api.schemas(item.name)).map(schema => schema.name) }))));
      const id = this.route.snapshot.queryParamMap.get('dataset');
      if (id) {
        const dataset = await this.api.dataset(id);
        if (!this.stopped && dataset.state === 'PUBLISHED') this.choose(dataset);
      }
    } catch (error) { if (!this.stopped) this.treeError.set(message(error)); }
  }

  ngOnDestroy() { this.stopped = true; this.turn++; clearTimeout(this.tick); }

  async loadTables(page = 0) {
    try {
      const data = await this.api.datasets({ page, size: 25 }, true);
      if (this.stopped) return;
      this.datasets.set(data.items);
      this.tablePage.set(data.page);
      this.tableTotal.set(data.total);
    } catch (error) { if (!this.stopped) this.treeError.set(message(error)); }
  }

  choose(dataset: Dataset) {
    this.activeDataset = dataset;
    this.change('SELECT *\nFROM ' + dataset.catalog + '.' + dataset.schema + '.' + dataset.table + '\nLIMIT 100');
  }

  digest(value: string | null) { return value !== null && /^[a-f0-9]{64}$/.test(value); }

  change(value: string) {
    this.text = value;
    const parts: { text: string; kind: string }[] = [];
    let offset = 0;
    for (const match of value.matchAll(lexical)) {
      const idx = match.index;
      if (idx > offset) parts.push({ text: value.slice(offset, idx), kind: 'plain' });
      const token = match[0];
      const kind = token.startsWith('--') || token.startsWith('/*') ? 'comment'
        : token.startsWith("'") ? 'string' : token.startsWith('"') ? 'plain' : /^\d/.test(token) ? 'number' : 'keyword';
      parts.push({ text: token, kind });
      offset = idx + token.length;
    }
    if (offset < value.length) parts.push({ text: value.slice(offset), kind: 'plain' });
    this.tokens.set(parts);
  }

  key(event: KeyboardEvent) {
    if ((event.ctrlKey || event.metaKey) && event.key === 'Enter') {
      event.preventDefault();
      void this.run();
    }
  }

  scroll(input: HTMLTextAreaElement, overlay: HTMLElement) {
    overlay.scrollTop = input.scrollTop;
    overlay.scrollLeft = input.scrollLeft;
  }

  async run() {
    if (this.busy() || !this.text.trim()) return;
    this.busy.set(true);
    this.output.set(undefined);
    this.current.set(undefined);
    this.error.set('');
    const turn = ++this.turn;
    try {
      const job = await this.api.submit(this.text);
      if (turn === this.turn) await this.poll(job.id, turn);
    } catch (error) {
      if (turn === this.turn) { this.busy.set(false); this.error.set(message(error)); }
    }
  }

  async restore(job: SavedQuery) {
    clearTimeout(this.tick);
    const turn = ++this.turn;
    this.change(job.sql);
    this.error.set('');
    this.output.set(undefined);
    this.busy.set(true);
    await this.poll(job.id, turn);
  }

  private async poll(id: string, turn: number) {
    try {
      const job = await this.api.query(id);
      if (turn !== this.turn) return;
      this.current.set(job);
      if (job.state === 'RUNNING') {
        this.tick = setTimeout(() => void this.poll(id, turn), 650);
        return;
      }
      if (job.state === 'COMPLETED') {
        const result = await this.api.results(id);
        if (turn === this.turn) this.output.set(result);
      } else this.error.set(job.error ?? 'La requête a échoué.');
    } catch (error) { if (turn === this.turn) this.error.set(message(error)); }
    if (turn === this.turn) {
      this.busy.set(false);
      void this.loadHistory();
    }
  }

  async loadHistory(page = 0) {
    try {
      const result = await this.api.history(page);
      if (!this.stopped) this.history.set(result);
    } catch (error) { if (!this.stopped) this.error.set(message(error)); }
  }
}
