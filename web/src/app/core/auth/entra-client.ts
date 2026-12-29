import type { IPublicClientApplication } from '@azure/msal-browser';
import { AppConfig } from '../config/app-config';

/**
 * Thin wrapper around MSAL for authMode=entra. MSAL is imported lazily so dev mode
 * (the local default) never downloads it.
 */
export class EntraClient {
  private constructor(
    private readonly pca: IPublicClientApplication,
    private readonly scopes: string[],
  ) {}

  static async create(config: AppConfig): Promise<EntraClient> {
    if (!config.entraTenantId || !config.entraClientId) {
      throw new Error('Entra sign-in is enabled but entraTenantId/entraClientId are not configured.');
    }
    const msal = await import('@azure/msal-browser');
    const pca = new msal.PublicClientApplication({
      auth: {
        clientId: config.entraClientId,
        authority: `https://login.microsoftonline.com/${config.entraTenantId}`,
        redirectUri: window.location.origin,
        postLogoutRedirectUri: `${window.location.origin}/login`,
      },
      cache: { cacheLocation: 'sessionStorage' },
    });
    await pca.initialize();
    const result = await pca.handleRedirectPromise();
    if (result?.account) {
      pca.setActiveAccount(result.account);
    } else if (!pca.getActiveAccount() && pca.getAllAccounts().length > 0) {
      pca.setActiveAccount(pca.getAllAccounts()[0]);
    }
    const scopes = config.apiScope ? [config.apiScope] : [`api://${config.entraClientId}/.default`];
    return new EntraClient(pca, scopes);
  }

  get signedIn(): boolean {
    return this.pca.getActiveAccount() !== null;
  }

  login(): Promise<void> {
    return this.pca.loginRedirect({ scopes: this.scopes });
  }

  logout(): Promise<void> {
    return this.pca.logoutRedirect({ account: this.pca.getActiveAccount() ?? undefined });
  }

  /** Silent token (MSAL caches and refreshes). Falls back to redirect when interaction is required. */
  async accessToken(): Promise<string | null> {
    const account = this.pca.getActiveAccount();
    if (!account) return null;
    try {
      const result = await this.pca.acquireTokenSilent({ scopes: this.scopes, account });
      return result.accessToken;
    } catch (err) {
      const msal = await import('@azure/msal-browser');
      if (err instanceof msal.InteractionRequiredAuthError) {
        await this.pca.acquireTokenRedirect({ scopes: this.scopes, account });
      }
      return null;
    }
  }
}
