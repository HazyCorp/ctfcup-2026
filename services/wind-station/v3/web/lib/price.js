export function price(kopecks) {
  const n = Number(kopecks || 0);
  const rub = Math.floor(Math.abs(n) / 100);
  const kop = Math.abs(n) % 100;
  const grouped = String(rub).replace(/\B(?=(\d{3})+(?!\d))/g, " ");
  return (n < 0 ? "−" : "") + grouped + "," + String(kop).padStart(2, "0") + " ₽";
}

export function toKopecks(rubles) {
  return Math.round(Number(rubles || 0) * 100);
}
