import { ChangeDetectionStrategy, Component, effect, inject, input } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { RouterLink } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';
import { PageTitle } from '../../shared/page-title';

/** Forbidden (role cannot open an area) and not-found pages. */
@Component({
  selector: 'dt-message-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatButtonModule, RouterLink],
  template: `
    <section class="dt-card dt-message">
      <p>
        @if (kind() === 'forbidden') {
          Your roles do not include this area of DataTrust. Ask a data steward if you need access.
        } @else {
          The page you asked for does not exist.
        }
      </p>
      <a mat-flat-button [routerLink]="auth.isAuthenticated() ? auth.homePath() : '/login'">Go to the catalogue</a>
    </section>
  `,
  styles: `.dt-message { max-width: 520px; padding: 24px; margin: 40px auto; }`,
})
export class MessagePage {
  protected readonly auth = inject(AuthService);
  private readonly title = inject(PageTitle);
  readonly kind = input<'forbidden' | 'not-found'>('not-found');

  constructor() {
    effect(() => this.title.set(this.kind() === 'forbidden' ? 'No access' : 'Page not found'));
  }
}
