import { useState } from 'react';
import { date, Empty } from '../../ui';
import { type Row } from '../shared/types';
import { useData } from '../shared/queries';
import { QueryState } from '../shared/presentation';
import { goPlan, after } from '../shared/format';

export function Calendar() {
  const [from, setFrom] = useState(after(0).slice(0, 10));
  const [mode, setMode] = useState('crews');

  const start = new Date(from + 'T00:00:00');
  const finish = new Date(start.getTime() + 7 * 86400000);

  const query = useData(
    '/calendar?' + new URLSearchParams({ from: start.toISOString(), to: finish.toISOString() }),
  );

  const rows: Row[] = query.data?.items || [];
  const resourceKey = mode === 'crews' ? 'crew_id' : 'vehicle_id';
  const resourceName = mode === 'crews' ? 'crew_name' : 'vehicle_name';
  const lanes = new Map<string, { name: string; tasks: Row[] }>();
  for (const task of rows) {
    const id = task[resourceKey] || '';
    const lane = lanes.get(id);
    if (lane) {
      lane.tasks.push(task);
    } else {
      lanes.set(id, {
        name: task[resourceName] || (mode === 'crews' ? 'Без бригады' : 'Без техники'),
        tasks: [task],
      });
    }
  }
  const days = Array.from({ length: 7 }, (_, i) => new Date(start.getTime() + i * 86400000));

  function intervalBar(task: Row, actual: boolean) {
    const from = actual ? task.started_at : task.planned_start;
    const until = actual ? task.accepted_at : task.planned_end;
    const label = actual ? 'Фактическая занятость' : 'По плану';
    const first = Math.max(start.getTime(), Date.parse(from));
    const last = Math.min(finish.getTime(), until ? Date.parse(until) : finish.getTime());
    if (last <= first) return null;
    const week = finish.getTime() - start.getTime();
    return (
      <button
        aria-label={task.title + ' · ' + label}
        title={label + ' · ' + date(from) + ' — ' + (until ? date(until) : 'до приёмки')}
        className={'restore-booking ' + (actual ? 'is-actual' : task.committed ? 'is-committed' : '')}
        style={{
          left: (100 * (first - start.getTime())) / week + '%',
          width: (100 * (last - first)) / week + '%',
        }}
        onClick={() => goPlan(task.plan_id)}
      />
    );
  }

  function shift(direction: number) {
    setFrom(new Date(start.getTime() + direction * 7 * 86400000).toLocaleDateString('en-CA'));
  }

  return (
    <>
      <div className="restore-subheading">
        <div>
          <h2>Календарь ресурсов</h2>
          <p className="muted">
            Синим показано плановое назначение, пунктиром — предварительное. Зелёная полоса показывает
            фактическую занятость от начала работы до приёмки.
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
        {lanes.size ? (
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

              {Array.from(lanes, ([id, lane]) => (
                <section className="restore-calendar-lane" key={id}>
                  <h3>{lane.name}</h3>
                  {lane.tasks.map((t) => (
                    <div className="restore-calendar-row" key={t.id}>
                      <button className="text-button" onClick={() => goPlan(t.plan_id)}>
                        {t.title}
                        <small>
                          {t.plan_title}
                          {t.occupied && ' · Занят до приёмки'}
                        </small>
                      </button>

                      <div className="restore-calendar-track">
                        {t.plan_status !== 'cancelled' && intervalBar(t, false)}
                        {t.started_at && (t.occupied || t.accepted_at) && intervalBar(t, true)}
                      </div>
                    </div>
                  ))}
                </section>
              ))}
            </div>
          </div>
        ) : (
          <Empty>На эту неделю назначений нет. Измените период или добавьте работы в план.</Empty>
        )}
      </QueryState>

      {query.data?.limit && rows.length === query.data.limit && (
        <p className="notice">Календарь показывает до {query.data.limit} назначений за период.</p>
      )}
      <p className="muted restore-section">
        Время показывается в часовом поясе браузера. Работа продолжает занимать ресурс, пока её
        результат не принят, даже если плановый срок уже прошёл.
      </p>
    </>
  );
}
