import { Component, computed, input, output } from '@angular/core';
import { Diagnostic, active } from './api';
import { Icon } from './icon';

@Component({selector:'fd-diagnostic',imports:[Icon],template:`
<section class="surface diagnostic" aria-label="Diagnostic de connexion">
  <h2>Test de connexion</h2>
  <div class="diagnostic-banner" [attr.data-state]="test()?.status" aria-live="polite">
    @if (busy()) {<span class="spinner"></span>} @else {<fd-icon [name]="test()?.status === 'SUCCEEDED' ? 'check' : test()?.status === 'FAILED' ? 'error' : 'bolt'"/>}
    <div><strong>{{title()}}</strong><p>{{test()?.error?.detail || description()}}</p></div>
  </div>
  @if (test(); as result) {
    <ol class="steps">
      @for(step of result.steps;track step.name){
        <li [attr.data-state]="step.status">
          <span class="step-icon">@if(step.status==='RUNNING'){<span class="spinner"></span>}@else{<fd-icon [name]="step.status==='PASSED'?'check':step.status==='FAILED'?'error':'dash'"/>}</span>
          <div><strong>{{names[step.name]}}</strong>@if(step.message){<small>{{step.message}}</small>}</div>
          <span class="step-status">{{states[step.status]}}</span>
        </li>
      }
    </ol>
    @if(result.duration_ms !== null){<p class="diagnostic-time">Durée observée <strong>{{result.duration_ms}} ms</strong></p>}
    @if(result.server_version){<p class="diagnostic-time">Version du serveur <strong>{{result.server_version}}</strong></p>}
    @if(running()){<button type="button" class="button compact" (click)="cancellation.emit()" [disabled]="result.status==='CANCEL_REQUESTED'">Annuler le test</button>}
  }
</section>`})
export class DiagnosticPanel {
  test=input<Diagnostic>();
  busy=input(false);
  cancellation=output<void>();
  running=computed(()=>active(this.test()));
  names:Record<string,string>={NETWORK:'Joindre le serveur',TLS:'Sécuriser la connexion',AUTHENTICATION:'S’authentifier',DATABASE:'Ouvrir la base'};
  states:Record<string,string>={PENDING:'En attente',RUNNING:'En cours',PASSED:'Réussi',FAILED:'Échec',SKIPPED:'Ignoré',NOT_ISOLABLE:'Non isolable'};
  title=computed(()=>(({SUCCEEDED:'Connexion réussie',FAILED:'Échec de la connexion',QUEUED:'Diagnostic en attente',RUNNING:'Diagnostic en cours',CANCEL_REQUESTED:'Annulation demandée',CANCELLED:'Diagnostic annulé'} as Record<string,string>)[this.test()?.status ?? ''] ?? (this.busy()?'Lancement du diagnostic':'Pas encore testée')));
  description=computed(()=>this.test()?.status==='SUCCEEDED'?'Vous pouvez enregistrer cette connexion.':this.running()?'Suivi des vérifications effectuées par le serveur.':'Lancez le test pour vérifier les paramètres de connexion.');
}
