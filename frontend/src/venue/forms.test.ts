import { describe, expect, it } from 'vitest';
import { minute, validateWindows } from './forms';

describe('venue hours forms', () => {
  it('accepts midnight and rejects malformed times', () => {
    expect(minute('24:00')).toBe(1440);
    expect(minute('09:30')).toBe(570);
    expect(() => minute('24:30')).toThrow();
  });

  it('checks overnight spillover into the next week', () => {
    const overnight = { day: 7, startMinute: 1320, endMinute: 120 };
    expect(
      validateWindows([overnight, { day: 1, startMinute: 120, endMinute: 180 }], true),
    ).toHaveLength(2);
    expect(() =>
      validateWindows([overnight, { day: 1, startMinute: 119, endMinute: 180 }], true),
    ).toThrow('overlap');
    expect(() => validateWindows([overnight], false)).toThrow();
  });
});
