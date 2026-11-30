import { Component, inject, signal, OnInit, OnDestroy } from '@angular/core';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { Subscription } from 'rxjs';
import { Api, Column, Preview, Source, Table, message } from './api';
import { Icon } from './icon';

@Component({selector:'fd-explorer', imports:[Icon,RouterLink], templateUrl:'explorer.html'})
export class Explorer implements OnInit, OnDestroy {
  private api=inject(Api);
  private route=inject(ActivatedRoute);
  private changes?: Subscription;
  private generation=0;
  private tableGeneration=0;
  id='';
  sources=signal<Source[]>([]);
  source=signal<Source|undefined>(undefined);
  schemas=signal<string[]>([]);
  tables=signal<Table[]>([]);
  selected=signal<Table|undefined>(undefined);
  columns=signal<Column[]>([]);
  preview=signal<Preview|undefined>(undefined);
  error=signal('');
  detailError=signal('');
  busy=signal(false);
  loadingDetail=signal(false);
  schema='';
  page=0;
  total=0;
  limit=25;
  tab: 'columns'|'preview'='columns';

  ngOnInit(){this.changes=this.route.paramMap.subscribe(params=>void this.load(params.get('id') ?? ''));}
  ngOnDestroy(){this.changes?.unsubscribe();this.generation++;this.tableGeneration++;}
  async load(id=this.id) {
    const turn=++this.generation;
    this.tableGeneration++;
    this.id=id;
    this.schema='';
    this.page=0;
    this.source.set(undefined);
    this.selected.set(undefined);
    this.tables.set([]);
    this.schemas.set([]);
    this.error.set('');
    this.busy.set(true);
    try {
      if (!id) {
        const result=await this.api.list('','',0,25);
        if (turn===this.generation) this.sources.set(result.items);
        return;
      }
      const [source,schemas]=await Promise.all([this.api.source(id),this.api.schemas(id)]);
      if (turn!==this.generation) return;
      this.source.set(source);
      this.schemas.set(schemas);
      if (schemas.length) await this.chooseSchema(schemas[0]);
    } catch(error:unknown) {if(turn===this.generation)this.error.set(message(error));}
    finally {if(turn===this.generation)this.busy.set(false);}
  }
  async chooseSchema(schema:string,page=0) {
    const turn=++this.tableGeneration;
    this.schema=schema;
    this.page=page;
    this.selected.set(undefined);
    this.tables.set([]);
    this.error.set('');
    try {
      const result=await this.api.tables(this.id,schema,'',page);
      if(turn===this.tableGeneration) {
        this.tables.set(result.items);
        this.total=result.total;
      }
    } catch(error:unknown){if(turn===this.tableGeneration)this.error.set(message(error));}
  }
  async choose(table:Table) {
    const turn=++this.tableGeneration;
    this.selected.set(table);
    this.columns.set([]);
    this.preview.set(undefined);
    this.detailError.set('');
    this.loadingDetail.set(true);
    this.tab='columns';
    try {
      const [info,columns]=await Promise.all([this.api.table(this.id,table.id),this.api.columns(this.id,table.id)]);
      if(turn===this.tableGeneration){this.selected.set(info);this.columns.set(columns);}
    } catch(error:unknown){if(turn===this.tableGeneration)this.detailError.set(message(error));}
    finally{if(turn===this.tableGeneration)this.loadingDetail.set(false);}
  }
  async showPreview() {
    const table=this.selected();
    if(!table)return;
    const turn=++this.tableGeneration;
    this.tab='preview';
    this.loadingDetail.set(true);
    this.detailError.set('');
    try {
      const preview=await this.api.preview(this.id,table.id,this.limit);
      if(turn===this.tableGeneration)this.preview.set(preview);
    } catch(error:unknown){if(turn===this.tableGeneration)this.detailError.set(message(error));}
    finally{if(turn===this.tableGeneration)this.loadingDetail.set(false);}
  }
  render(cell:unknown){return cell===null ? 'NULL' : String(cell);}
}
