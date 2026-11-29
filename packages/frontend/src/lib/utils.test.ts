import { describe, expect, it } from 'vitest';
import { cn, findNull } from './utils.ts';

describe('findNull', () => {
  it('returns the index of the first null byte', () => {
    expect(findNull(new Uint8Array([1, 2, 0, 4]), 0)).toBe(2);
    expect(findNull(new Uint8Array([1, 2, 0, 4]), 1)).toBe(2);
  });

  it('returns the length when no null byte exists', () => {
    expect(findNull(new Uint8Array([1, 2, 3]), 0)).toBe(3);
    expect(findNull(new Uint8Array([]), 0)).toBe(0);
  });
});

describe('cn', () => {
  it('merges conflicting Tailwind classes', () => {
    expect(cn('px-2', 'px-4')).toBe('px-4');
  });

  it('ignores falsy values', () => {
    expect(cn('text-sm', false, undefined, null, 'font-bold')).toBe('text-sm font-bold');
  });
});
