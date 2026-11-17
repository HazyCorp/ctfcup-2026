export function money(value: unknown) {
  return Number(value || 0).toLocaleString('ru-RU', { maximumFractionDigits: 2 }) + ' ₽';
}

export function quantity(value: unknown) {
  return Number(value || 0).toLocaleString('ru-RU', { maximumFractionDigits: 3 });
}

export function lines(value: unknown): string[] {
  return String(value || '')
    .split('\n')
    .map((s) => s.trim())
    .filter(Boolean);
}

export function iso(value: string) {
  return new Date(value).toISOString();
}

export function after(minutes: number) {
  return new Date(Date.now() + minutes * 60000).toISOString();
}

export function goPlan(id: string) {
  location.hash = 'restoration/plan/' + id;
}

export function download(data: Blob, filename: string) {
  const url = URL.createObjectURL(data),
    anchor = document.createElement('a');

  anchor.href = url;
  anchor.download = filename;
  anchor.click();
  window.setTimeout(() => URL.revokeObjectURL(url), 1000);
}
