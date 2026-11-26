import { type Access } from './shared/types';
import { useDirectory } from './shared/queries';
import { Resources } from './resources/Resources';
import { Stock } from './stock/Stock';
import { Workbench } from './plans/Workbench';
import { PlanBoard } from './plans/PlanBoard';
import { Templates } from './templates/Templates';
import { Calendar } from './calendar/Calendar';
import './restoration.css';

export function Restoration({ route, can, userId }: Access & { route: string }) {
  const parts = route.split('/');
  const section = parts[1] || 'plans';
  const directory = useDirectory(section);
  const tabs = [
    ['plans', 'Планы'],
    ['resources', 'Ресурсы'],
    ['stock', 'Склад'],
    ['calendar', 'Календарь'],
    ['templates', 'Шаблоны'],
  ];

  return (
    <div className="restoration">
      <div className="page-heading">
        <h1>Аварийное восстановление</h1>
      </div>

      <nav className="restore-nav" aria-label="Аварийное восстановление">
        {tabs.map(([id, name]) => (
          <a
            href={'#restoration' + (id === 'plans' ? '' : '/' + id)}
            key={id}
            aria-current={(section === 'plan' ? 'plans' : section) === id ? 'page' : undefined}
          >
            {name}
          </a>
        ))}
      </nav>

      {section === 'plan' && parts[2] ? (
        <Workbench key={parts[2]} id={parts[2]} directory={directory} can={can} userId={userId} />
      ) : section === 'resources' ? (
        <Resources directory={directory} can={can} userId={userId} />
      ) : section === 'stock' ? (
        <Stock directory={directory} can={can} userId={userId} />
      ) : section === 'calendar' ? (
        <Calendar />
      ) : section === 'templates' ? (
        <Templates directory={directory} can={can} userId={userId} />
      ) : (
        <PlanBoard directory={directory} can={can} userId={userId} />
      )}
    </div>
  );
}
