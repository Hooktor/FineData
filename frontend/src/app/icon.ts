import { Component, input } from '@angular/core';

@Component({selector:'fd-icon', template: `
<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
  @switch (name()) {
    @case ('logo') { <path d="m12 3 9 5-9 5-9-5 9-5Zm-9 9 9 5 9-5M3 16l9 5 9-5"/> }
    @case ('database') { <ellipse cx="12" cy="5" rx="7.5" ry="3"/><path d="M4.5 5v14c0 4 15 4 15 0V5M4.5 12c0 4 15 4 15 0"/> }
    @case ('table') { <rect x="3" y="4" width="18" height="16" rx="2"/><path d="M3 9h18M3 14h18M9 9v11"/> }
    @case ('box') { <path d="m12 3 9 5v8l-9 5-9-5V8l9-5ZM3 8l9 5 9-5m-9 5v8"/> }
    @case ('jobs') { <path d="M3 12h4l3-7 4 14 3-7h4"/> }
    @case ('plus') { <path d="M12 5v14M5 12h14"/> }
    @case ('search') { <circle cx="10" cy="10" r="6"/><path d="m15 15 5 5"/> }
    @case ('chevron') { <path d="m9 6 6 6-6 6"/> }
    @case ('arrow') { <path d="M19 12H5m6-6-6 6 6 6"/> }
    @case ('bolt') { <path d="m13 2-9 12h7l-1 8 10-12h-7l1-8Z"/> }
    @case ('check') { <path d="m5 12 4 4 10-10"/> }
    @case ('error') { <circle cx="12" cy="12" r="9"/><path d="M12 8v4m0 4h.01"/> }
    @case ('more') { <circle cx="5" cy="12" r="1"/><circle cx="12" cy="12" r="1"/><circle cx="19" cy="12" r="1"/> }
    @case ('eye') { <path d="M2 12s4-6 10-6 10 6 10 6-4 6-10 6S2 12 2 12Z"/><circle cx="12" cy="12" r="2.5"/> }
    @case ('folder') { <path d="M3 6h7l2 2h9v12H3z"/> }
    @case ('key') { <circle cx="8" cy="9" r="4"/><path d="m11 12 8 8m-4-4 3-3m-1 5 3-3"/> }
    @default { <path d="M5 12h14"/> }
  }
</svg>`})
export class Icon { name = input.required<string>(); }
