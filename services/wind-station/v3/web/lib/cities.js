export const cities = [
  { name: "Калининград", stations: 96, x: 62, y: 168 },
  { name: "Санкт-Петербург", stations: 412, x: 178, y: 122 },
  { name: "Мурманск", stations: 74, x: 214, y: 54 },
  { name: "Архангельск", stations: 88, x: 262, y: 82 },
  { name: "Москва", stations: 738, x: 224, y: 172 },
  { name: "Нижний Новгород", stations: 164, x: 288, y: 166 },
  { name: "Казань", stations: 141, x: 342, y: 160 },
  { name: "Сочи", stations: 112, x: 232, y: 268 },
  { name: "Волгоград", stations: 126, x: 292, y: 232 },
  { name: "Самара", stations: 138, x: 372, y: 208 },
  { name: "Уфа", stations: 121, x: 424, y: 192 },
  { name: "Екатеринбург", stations: 268, x: 468, y: 156 },
  { name: "Новосибирск", stations: 232, x: 596, y: 188 },
  { name: "Красноярск", stations: 174, x: 664, y: 164 },
  { name: "Иркутск", stations: 128, x: 738, y: 196 },
  { name: "Якутск", stations: 66, x: 812, y: 112 },
  { name: "Владивосток", stations: 98, x: 884, y: 248 },
  { name: "Петропавловск-Камчатский", stations: 34, x: 952, y: 158 }
];

export function totalStations() {
  return cities.reduce((acc, c) => acc + c.stations, 0);
}
