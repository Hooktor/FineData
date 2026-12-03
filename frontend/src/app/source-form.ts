import { Component, OnInit, OnDestroy, computed, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Api, Connector, Diagnostic, Input, active, message, engineLabels } from './api';
import { Icon } from './icon';
import { DiagnosticPanel } from './diagnostic-panel';

@Component({selector:'fd-source-form', imports:[Icon,RouterLink,ReactiveFormsModule,DiagnosticPanel], templateUrl:'source-form.html'})
export class SourceForm implements OnInit, OnDestroy {
  private api=inject(Api);
  private router=inject(Router);
  id=inject(ActivatedRoute).snapshot.paramMap.get('id') ?? undefined;
  private fb=inject(FormBuilder).nonNullable;
  engines=signal<Connector[]>([]);
  engine=signal('');
  readonly selected = computed(() => this.engines().find(option => option.engine === this.engine()));
  readonly engineLabel = computed(() => engineLabels[this.engine()] ?? this.engine());
  readonly descriptions: Readonly<Record<string, string>> = {
    sqlserver: 'Authentification SQL et navigation par schéma',
    postgresql: 'Navigation par schéma et lecture par curseur',
    mysql: 'Navigation par base et lecture par curseur'
  };
  diagnostic=signal<Diagnostic|undefined>(undefined);
  error=signal('');
  busy=signal(false);
  saving=signal(false);
  show=signal(false);
  loading=signal(true);
  private stopped=false;
  form=this.fb.group({
    name:['',[Validators.required,Validators.maxLength(128)]],
    host:['',[Validators.required,Validators.maxLength(253),Validators.pattern('[a-zA-Z0-9][a-zA-Z0-9.-]*')]],
    port:[1433,[Validators.required,Validators.min(1),Validators.max(65535)]],
    database:['',[Validators.required,Validators.maxLength(128)]],
    username:['',[Validators.required,Validators.maxLength(128)]],
    password:['',[Validators.required,Validators.maxLength(1024)]],
    tls_enabled:[true], trust_server_certificate:[false],
    timeout_seconds:[30,[Validators.required,Validators.min(1),Validators.max(60)]],
  });
  async ngOnInit() {
    this.form.valueChanges.subscribe(() => { if (!this.busy()) this.diagnostic.set(undefined); });
    try {
      this.engines.set(await this.api.connectors());
      if (this.id) {
        const source=await this.api.source(this.id);
        this.setEngine(source.engine);
        this.form.patchValue(source);
      }
    } catch (error: unknown) {
      this.error.set(message(error));
    } finally {
      this.loading.set(false);
    }
  }
  ngOnDestroy() {
    this.stopped=true;
    const test=this.diagnostic();
    if (test && active(test)) void this.api.cancel(test.id).catch(() => {});
    this.form.controls.password.reset('');
  }
  choose(engine: Connector) {
    this.setEngine(engine.engine);
    this.form.controls.port.setValue(engine.default_port);
  }
  private setEngine(engine: string) {
    this.engine.set(engine);
    this.form.controls.database.setValidators(engine === 'mysql'
      ? [Validators.required, Validators.pattern('[a-zA-Z0-9_$-]{1,64}')]
      : [Validators.required, Validators.maxLength(128)]);
    this.form.controls.database.updateValueAndValidity();
  }
  private values(): Input {
    const value=this.form.getRawValue();
    return {...value, engine:this.engine(), trust_server_certificate:value.tls_enabled && value.trust_server_certificate};
  }
  invalid(field: keyof typeof this.form.controls) {
    const fieldControl=this.form.controls[field];
    return fieldControl.touched && fieldControl.invalid;
  }
  async runTest() {
    this.form.markAllAsTouched();
    if (this.form.invalid || this.busy()) return;
    this.busy.set(true);
    this.diagnostic.set(undefined);
    this.error.set('');
    try {
      let test=await this.api.test(this.values());
      if (this.stopped) { if (active(test)) await this.api.cancel(test.id); return; }
      this.diagnostic.set(test);
      const deadline=Date.now()+150_000;
      while (active(test) && !this.stopped && Date.now()<deadline) {
        await new Promise(resolve=>setTimeout(resolve,350));
        if (this.stopped) break;
        test=await this.api.diagnostic(test.id);
        this.diagnostic.set(test);
      }
      if (active(test) && !this.stopped) {
        this.diagnostic.set(await this.api.cancel(test.id));
        this.error.set('Le suivi du diagnostic a atteint son délai maximal.');
      }
    } catch (error:unknown) {
      this.error.set(message(error));
    } finally { this.busy.set(false); }
  }
  async cancel() {
    const test=this.diagnostic();
    if (!test) return;
    try {this.diagnostic.set(await this.api.cancel(test.id));}
    catch (error:unknown){this.error.set(message(error));}
  }
  async save() {
    const test=this.diagnostic();
    if (this.form.invalid || test?.status!=='SUCCEEDED' || this.saving()) return;
    this.saving.set(true);
    this.error.set('');
    try {
      await this.api.save(this.values(),test.id,this.id);
      await this.router.navigate(['/sources']);
    } catch (error:unknown) { this.error.set(message(error)); }
    finally {this.saving.set(false);}
  }
}
