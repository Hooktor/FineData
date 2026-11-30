import { Component } from '@angular/core';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { Icon } from './icon';

@Component({selector:'app-root', imports:[RouterLink,RouterLinkActive,RouterOutlet,Icon], template:`
<a class="skip" href="#work">Aller au contenu</a>
<div class="shell">
  <aside class="sidebar">
    <a routerLink="/dashboard" class="brand"><span class="brand-mark"><fd-icon name="logo"/></span><span>FineData</span></a>
    <nav aria-label="Navigation principale">
      <a routerLink="/dashboard" routerLinkActive="selected"><fd-icon name="logo"/> Tableau de bord</a>
      <a routerLink="/sources" routerLinkActive="selected"><fd-icon name="database"/> Data Sources</a>
      <a routerLink="/explorer" routerLinkActive="selected"><fd-icon name="table"/> Source Explorer</a>
      <a routerLink="/storage" routerLinkActive="selected" [routerLinkActiveOptions]="{exact:true}"><fd-icon name="box"/> Storage</a>
      <a routerLink="/storage/jobs" routerLinkActive="selected"><fd-icon name="jobs"/> Storage Jobs</a>
      <a routerLink="/catalog" routerLinkActive="selected"><fd-icon name="folder"/> Data Catalog</a>
      <a routerLink="/sql" routerLinkActive="selected"><fd-icon name="table"/> SQL Explorer</a>
      <a routerLink="/benchmarks" routerLinkActive="selected"><fd-icon name="jobs"/> Benchmarks</a>
    </nav>
    <div class="workspace"><span class="workspace-icon"><fd-icon name="folder"/></span><div><strong>Espace local</strong><small>FineData</small></div></div>
  </aside>
  <div class="main">
    <header class="topbar"><span>Espace de travail</span><a href="/swagger-ui/index.html" target="_blank" rel="noopener">Documentation API <fd-icon name="chevron"/></a></header>
    <main id="work"><router-outlet/></main>
  </div>
</div>`})
export class Shell {}
