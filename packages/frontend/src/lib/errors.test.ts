import { describe, expect, it } from 'vitest';
import { errorMessage } from './errors.ts';

describe('errorMessage', () => {
  it('returns the message of an Error', () => {
    expect(errorMessage(new Error('boom'))).toBe('boom');
  });

  it('returns a non-empty string as-is', () => {
    expect(errorMessage('failed')).toBe('failed');
  });

  it('falls back for unknown or empty values', () => {
    expect(errorMessage(null)).toBe('未知错误');
    expect(errorMessage({})).toBe('未知错误');
    expect(errorMessage(new Error(''), 'fallback')).toBe('fallback');
  });
});
