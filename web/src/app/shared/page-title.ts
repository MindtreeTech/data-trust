import { Injectable, inject, signal } from '@angular/core';
import { Title } from '@angular/platform-browser';

/** Page heading shown in the top bar (mock-ups put the title next to the "Synthetic demo data" tag). */
@Injectable({ providedIn: 'root' })
export class PageTitle {
  private readonly title = inject(Title);
  readonly heading = signal('');

  set(heading: string): void {
    this.heading.set(heading);
    this.title.setTitle(heading ? `${heading} · DataTrust` : 'DataTrust');
  }
}
