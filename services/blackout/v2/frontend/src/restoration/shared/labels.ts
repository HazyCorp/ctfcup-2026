export const units: Record<string, string> = {
  piece: 'шт.',
  meter: 'м',
  kg: 'кг',
  liter: 'л',
  set: 'компл.',
};

export const vehicleKinds: Record<string, string> = {
  transport: 'Транспорт',
  crane: 'Автокран',
  generator: 'Генератор',
  laboratory: 'Лаборатория',
  excavator: 'Экскаватор',
};

export const stateNames: Record<string, string> = {
  draft: 'Черновик',
  submitted: 'На согласовании',
  approved: 'Согласован',
  active: 'В работе',
  completed: 'Завершён',
  cancelled: 'Отменён',
  pending: 'Ожидает',
  running: 'Выполняется',
  blocked: 'Приостановлена',
  review: 'На приёмке',
  ready: 'Готова',
  unavailable: 'Недоступна',
  maintenance: 'На обслуживании',
  retired: 'Выведена',
  normal: 'Обычный',
  low: 'Низкий',
  high: 'Высокий',
  critical: 'Критический',
};

export const actionNames: Record<string, string> = {
  submit: 'Передать на согласование',
  approve: 'Согласовать план',
  reject: 'Вернуть на доработку',
  reopen: 'Отозвать в черновик',
  start: 'Запустить план',
  complete: 'Завершить план',
  cancel: 'Отменить план',
  task_start: 'Начать работу',
  progress: 'Обновить ход работ',
  block: 'Приостановить работу',
  resume: 'Возобновить работу',
  report: 'Передать результат',
  accept: 'Принять работу',
  reject_report: 'Вернуть отчёт',
};

export const eventNames: Record<string, string> = {
  created: 'План создан',
  edited: 'Условия изменены',
  task_created: 'Работа добавлена',
  task_edited: 'Работа изменена',
  task_deleted: 'Работа удалена',
  plan_submit: 'План передан на согласование',
  plan_approve: 'План согласован',
  plan_reject: 'План возвращён',
  plan_reopen: 'План отозван',
  plan_start: 'Восстановление начато',
  plan_complete: 'План завершён',
  plan_cancel: 'План отменён',
  task_start: 'Работа начата',
  task_progress: 'Обновлён ход работ',
  task_block: 'Работа приостановлена',
  task_resume: 'Работа возобновлена',
  task_report: 'Передан отчёт',
  task_accept: 'Работа принята',
  task_reject_report: 'Отчёт возвращён',
  crew_leader_changed: 'Смена руководителя бригады',
  comment: 'Сообщение штаба',
  template_applied: 'Применён шаблон',
};

export const ledgerNames: Record<string, string> = {
  receipt: 'Поступление',
  writeoff: 'Списание',
  transfer_out: 'Отправка',
  transfer_in: 'Получение',
  reserve: 'Резервирование',
  release: 'Освобождение',
  consume: 'Расход на работы',
};
