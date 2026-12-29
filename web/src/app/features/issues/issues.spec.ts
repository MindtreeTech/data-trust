import { needsRootCause } from './issue-panel';
import { issueQuery } from './issues.page';

describe('issueQuery', () => {
  it('maps toolbar views to API parameters', () => {
    expect(issueQuery('open', null, 0)).toEqual({ status: 'open', page: 0, size: 25 });
    expect(issueQuery('mine', null, 0)).toEqual({ status: 'open', mine: 'true', page: 0, size: 25 });
    expect(issueQuery('pastSla', 'FIN', 2)).toEqual({ status: 'open', pastSla: 'true', domain: 'FIN', page: 2, size: 25 });
    expect(issueQuery('all', null, 0)['status']).toBe('all');
  });
});

describe('needsRootCause', () => {
  it('requires a root cause to resolve or close critical issues', () => {
    expect(needsRootCause('CRITICAL', 'RESOLVED', '')).toBe(true);
    expect(needsRootCause('CRITICAL', 'CLOSED', '  ')).toBe(true);
    expect(needsRootCause('CRITICAL', 'RESOLVED', 'FX table late')).toBe(false);
    expect(needsRootCause('CRITICAL', 'FIX_IN_TEST', '')).toBe(false);
    expect(needsRootCause('MEDIUM', 'RESOLVED', '')).toBe(false);
  });
});
