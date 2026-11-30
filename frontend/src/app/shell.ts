import { Component } from '@angular/core';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { Icon } from './icon';

@Component({selector:'app-root', imports:[RouterLink,RouterLinkActive,RouterOutlet,Icon], template:`
<a class="skip" href="#work">Aller au contenu</a>
<div class="shell">
  <aside class="sidebar">
    <a routerLink="/sources" class="brand"><span class="brand-mark"><fd-icon name="logo"/></span><span>FineData</span></a>
    <nav aria-label="Navigation principale">
      <a routerLink="/sources" routerLinkActive="selected"><fd-icon name="database"/> Data Sources</a>
      <a routerLink="/explorer" routerLinkActive="selected"><fd-icon name="table"/> Source Explorer</a>
      <div class="nav-future"><fd-icon name="box"/> <span>Storage</span><small>À venir</small></div>
      <div class="nav-future"><fd-icon name="jobs"/> <span>Storage Jobs</span><small>À venir</small></div>
    </nav>
    <div class="workspace"><span class="workspace-icon"><fd-icon name="folder"/></span><div><strong>Espace local</strong><small>FineData</small></div></div>
  </aside>
  <div class="main">
    <header class="topbar"><span>Espace de travail</span><a href="/swagger-ui/index.html" target="_blank" rel="noopener">Documentation API <fd-icon name="chevron"/></a></header>
    <main id="work"><router-outlet/></main>
  </div>
</div>`})
export class Shell {}
