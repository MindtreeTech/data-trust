import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { AppConfigService } from '../config/app-config';
import {
  Approval,
  ApprovalDetail,
  Decision,
  Issue,
  IssueDetail,
  IssuePatch,
  NewApproval,
  NewIssue,
  Problem,
  SearchResult,
} from './api.models';

/** Mutations and one-off lookups. Page reads use `httpResource` with `AppConfigService.api()`. */
@Injectable({ providedIn: 'root' })
export class ApiService {
  private readonly http = inject(HttpClient);
  private readonly cfg = inject(AppConfigService);

  /** Dataset lookup for pickers (New issue dialog). */
  searchDatasets(q: string, size = 10): Promise<SearchResult> {
    return firstValueFrom(
      this.http.get<SearchResult>(this.cfg.api('/search'), { params: { q, page: 0, size } }),
    );
  }

  createIssue(body: NewIssue): Promise<Issue> {
    return firstValueFrom(this.http.post<Issue>(this.cfg.api('/issues'), body));
  }

  updateIssue(id: string, patch: IssuePatch): Promise<IssueDetail> {
    return firstValueFrom(
      this.http.patch<IssueDetail>(this.cfg.api(`/issues/${encodeURIComponent(id)}`), patch),
    );
  }

  createApproval(body: NewApproval): Promise<Approval> {
    return firstValueFrom(this.http.post<Approval>(this.cfg.api('/approvals'), body));
  }

  decide(id: string, decision: Decision, reason?: string): Promise<ApprovalDetail> {
    return firstValueFrom(
      this.http.post<ApprovalDetail>(
        this.cfg.api(`/approvals/${encodeURIComponent(id)}/decision`),
        { decision, ...(reason ? { reason } : {}) },
      ),
    );
  }

  resubmit(id: string): Promise<Approval> {
    return firstValueFrom(
      this.http.post<Approval>(this.cfg.api(`/approvals/${encodeURIComponent(id)}/resubmit`), {}),
    );
  }

  adminAction(path: '/admin/certification/expire' | '/admin/search/reindex' | '/admin/catalog/sync'): Promise<unknown> {
    return firstValueFrom(this.http.post(this.cfg.api(path), {}));
  }
}

/** Human-readable message from an RFC 9457 problem response or a network failure. */
export function errorMessage(err: unknown): string {
  if (err instanceof HttpErrorResponse) {
    if (err.status === 0) return 'Cannot reach the DataTrust API.';
    const body = parseProblem(err.error);
    const extra = body?.errors?.length ? ` ${body.errors.join('; ')}` : '';
    if (body?.detail) return body.detail + extra;
    if (err.status === 403) return 'You do not have permission to do this.';
    if (body?.title) return body.title + extra;
    return `Request failed (HTTP ${err.status}).`;
  }
  if (err instanceof Error) return err.message;
  return 'Something went wrong.';
}

function parseProblem(body: unknown): Problem | null {
  if (!body) return null;
  if (typeof body === 'string') {
    try {
      return JSON.parse(body) as Problem;
    } catch {
      return { detail: body };
    }
  }
  return typeof body === 'object' ? (body as Problem) : null;
}
