import { useState } from 'react';
import { date, Empty } from '../../ui';
import { type Directory, type Row } from '../shared/types';
import { useData } from '../shared/queries';
import { QueryState } from '../shared/presentation';
import { goPlan, after } from '../shared/format';

export function Calendar({ directory }: { directory: Directory }) {
  const [from, setFrom] = useState(after(0).slice(0, 10));
  const [mode, setMode] = useState('crews');

  const start = new Date(from + 'T00:00:00');
  const finish = new Date(start.getTime() + 7 * 86400000);

  const query = useData(
    '/calendar?' + new URLSearchParams({ from: start.toISOString(), to: finish.toISOString() }),
  );

  const rows: Row[] = query.data?.items || [];
  const resourceKey = mode === 'crews' ? 'crew_id' : 'vehicle_id';
  const resources = mode === 'crews' ? directory.crews : directory.vehicles;
  const lanes: Array<Row & { tasks: Row[] }> = [
    ...resources,
    { id: '', name: mode === 'crews' ? 'Без бригады' : 'Без техники' },
  ]
    .map((r) => ({ ...r, tasks: rows.filter((t) => (t[resourceKey] || '') === r.id) }))
    .filter((l) => l.tasks.length > 0);
  const days = Array.from({ length: 7 }, (_, i) => new Date(start.getTime() + i * 86400000));

  function shift(direction: number) {
    setFrom(new Date(start.getTime() + direction * 7 * 86400000).toLocaleDateString('en-CA'));
  }

  return (
    <>
      <div className="restore-subheading">
        <div>
          <h2>Календарь ресурсов</h2>
          <p className="muted">
            Сплошная полоса — закреплённое назначение. Пунктир — черновик или план на согласовании.
          </p>
        </div>
      </div>

      <div className="toolbar">
        <button onClick={() => shift(-1)} aria-label="Предыдущая неделя">
          Неделей раньше
        </button>

        <label>
          Начало недели
          <input
            type="date"
            value={from}
            onChange={(e) => {
              if (e.target.value) setFrom(e.target.value);
            }}
          />
        </label>

        <button onClick={() => shift(1)}>Неделей позже</button>
        <select
          aria-label="Ресурсы календаря"
          value={mode}
          onChange={(e) => setMode(e.target.value)}
        >
          <option value="crews">Бригады</option>
          <option value="vehicles">Техника</option>
        </select>
      </div>

      <QueryState query={query}>
        {lanes.length ? (
          <div className="restore-calendar-scroll">
            <div className="restore-calendar">
              <div className="restore-calendar-head">
                <span>Ресурс / работа</span>
                <div>
                  {days.map((d) => (
                    <span key={d.toISOString()}>
                      {d.toLocaleDateString('ru-RU', {
                        weekday: 'short',
                        day: 'numeric',
                        month: 'short',
                      })}
                    </span>
                  ))}
                </div>
              </div>

              {lanes.map((lane) => (
                <section className="restore-calendar-lane" key={lane.id}>
                  <h3>{lane.name}</h3>
                  {lane.tasks.map((t) => {
                    const left = Math.max(
                      0,
                      ((new Date(t.planned_start).getTime() - start.getTime()) / (7 * 86400000)) *
                        100,
                    );
                    const right = Math.min(
                      100,
                      ((new Date(t.planned_end).getTime() - start.getTime()) / (7 * 86400000)) *
                        100,
                    );

                    return (
                      <div className="restore-calendar-row" key={t.id}>
                        <button className="text-button" onClick={() => goPlan(t.plan_id)}>
                          {t.title}
                          <small>{t.plan_title}</small>
                        </button>

                        <div className="restore-calendar-track">
                          <button
                            aria-label={'Открыть ' + t.title}
                            title={date(t.planned_start) + ' — ' + date(t.planned_end)}
                            className={'restore-booking ' + (t.committed ? 'is-committed' : '')}
                            style={{ left: left + '%', width: Math.max(1, right - left) + '%' }}
                            onClick={() => goPlan(t.plan_id)}
                          />
                        </div>
                      </div>
                    );
                  })}
                </section>
              ))}
            </div>
          </div>
        ) : (
          <Empty>На эту неделю назначений нет. Измените период или добавьте работы в план.</Empty>
        )}
      </QueryState>

      <p className="muted restore-section">
        Время показывается в часовом поясе браузера. Работа продолжает занимать ресурс, пока её
        результат не принят, даже если плановый срок уже прошёл.
      </p>
    </>
  );
}
