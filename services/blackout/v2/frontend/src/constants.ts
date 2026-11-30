export const roles: Record<string, string> = {
  dispatcher: 'Диспетчер',
  senior_dispatcher: 'Старший диспетчер',
  engineer: 'Инженер',
  crew_lead: 'Руководитель бригады',
  org_admin: 'Администратор организации',
};

export const assetTypes: Record<string, string> = {
  substation: 'Подстанция',
  transformer: 'Трансформатор',
  bus: 'Секция шин',
  line: 'Линия',
  switch: 'Коммутационный аппарат',
  consumer: 'Потребитель',
};

export const pages: [string, string][] = [
  ['overview', 'Обзор сети'],
  ['topology', 'Схема сети'],
  ['assets', 'Оборудование'],
  ['incidents', 'Аварии'],
  ['switching', 'Переключения'],
  ['workorders', 'Наряды'],
  ['crew', 'Кабинет бригады'],
  ['planned-outages', 'Плановые отключения'],
  ['shifts', 'Журнал и смены'],
  ['members', 'Сотрудники и районы'],
  ['clients', 'Интеграции'],
  ['diagnostics', 'Диагностика'],
  ['profile', 'Профиль и сессии'],
];
