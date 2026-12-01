export function text(form: FormData, key: string) {
  return String(form.get(key) ?? '').trim();
}

export function minute(input: string) {
  if (input === '24:00') return 1440;
  if (!/^([01]\d|2[0-3]):[0-5]\d$/.test(input)) throw new Error('Enter times in HH:MM format.');
  return Number(input.slice(0, 2)) * 60 + Number(input.slice(3));
}

export function validateWindows<T extends { day: number; startMinute: number; endMinute: number }>(
  windows: T[],
  overnight: boolean,
) {
  const slices: { day: number; start: number; end: number }[] = [];
  for (const { day, startMinute, endMinute } of windows) {
    if (
      startMinute >= 1440 ||
      startMinute === endMinute ||
      (!overnight && startMinute > endMinute)
    ) {
      throw new Error('Check the opening and closing times for each window.');
    }
    slices.push({ day, start: startMinute, end: endMinute < startMinute ? 1440 : endMinute });
    if (endMinute < startMinute && endMinute > 0)
      slices.push({ day: (day % 7) + 1, start: 0, end: endMinute });
  }
  slices.sort((a, b) => a.day - b.day || a.start - b.start);
  if (
    slices.some(
      (row, index) =>
        index > 0 && row.day === slices[index - 1].day && row.start < slices[index - 1].end,
    )
  ) {
    throw new Error('Opening windows overlap.');
  }
  return windows;
}

export function isoDateInZone(zone: string) {
  const fields = new Intl.DateTimeFormat('en-CA', {
    timeZone: zone,
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  }).formatToParts(new Date());
  const part = (name: string) => fields.find(({ type }) => type === name)?.value;
  return [part('year'), part('month'), part('day')].join('-');
}
