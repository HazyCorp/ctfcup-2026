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
  ['assets', 'Оборудование'],
  ['incidents', 'Аварии'],
  ['shifts', 'Журнал и смены'],
  ['members', 'Сотрудники и районы'],
  ['profile', 'Профиль и сессии'],
];
