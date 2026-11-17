import { useState } from 'react';
import {
  ReactFlow,
  Background,
  Controls,
  addEdge,
  applyNodeChanges,
  applyEdgeChanges,
  type Node,
  type Edge,
} from '@xyflow/react';
import { api, post } from '../../api';
import { Badge, ErrorMessage } from '../../ui';
import { useRows, useSave } from '../shared/queries';
import { type Row } from '../shared/types';
import { heading } from '../shared/heading';
import { Loading } from '../shared/Loading';
import { Network } from '../overview/Network';

export function Topology({ can }: { can: (r: string) => boolean }) {
  const q = useRows('topology'),
    assets = useRows('assets'),
    districts = useRows('districts'),
    telemetry = useRows('telemetry');

  const [selected, setSelected] = useState(''),
    [editing, setEditing] = useState(false),
    [district, setDistrict] = useState(''),
    [nodes, setNodes] = useState<Node[]>([]),
    [edges, setEdges] = useState<Edge[]>([]),
    [asset, setAsset] = useState(''),
    [impactAsset, setImpactAsset] = useState(''),
    [impact, setImpact] = useState<Row>();

  const save = useSave();

  const graph =
    q.data?.items.find((g) => g.id === selected) ||
    q.data?.items.find((g) => g.status === 'published') ||
    q.data?.items[0];

  function start(fresh: boolean) {
    setDistrict(fresh ? districts.data?.items[0]?.id || '' : graph?.district_id || '');
    setNodes(
      fresh
        ? []
        : (graph?.nodes || []).map((n: Row) => ({
            id: n.id,
            position: { x: n.x, y: n.y },
            data: { label: assets.data?.items.find((a) => a.id === n.id)?.designation || 'Объект' },
          })),
    );
    setEdges(fresh ? [] : graph?.edges || []);
    setSelected(fresh ? '' : graph?.id || '');
    setEditing(true);
  }

  async function store() {
    await save.run(
      () =>
        api(`/api/topology${selected ? '/' + selected : ''}`, {
          method: selected ? 'PUT' : 'POST',
          body: JSON.stringify({
            district_id: district,
            nodes: nodes.map((n) => ({ id: n.id, x: n.position.x, y: n.position.y })),
            edges: edges.map((e) => ({ id: e.id, source: e.source, target: e.target })),
            ...(selected ? { version: graph?.version } : {}),
          }),
        }),
      () => setEditing(false),
    );
  }

  return (
    <>
      {heading(
        'Схема сети',
        can('engineer') && (
          <div className="actions">
            <button onClick={() => start(true)}>Новый черновик</button>
            {graph?.status === 'draft' && (
              <button onClick={() => start(false)}>Редактировать</button>
            )}
          </div>
        ),
      )}

      <Loading q={q} />
      <div className="toolbar">
        {!editing && (
          <select
            aria-label="Версия схемы"
            style={{ maxWidth: 430 }}
            value={graph?.id || ''}
            onChange={(e) => setSelected(e.target.value)}
          >
            {q.data?.items.map((g) => (
              <option key={g.id} value={g.id}>
                {districts.data?.items.find((d) => d.id === g.district_id)?.name} —{' '}
                {g.status === 'published'
                  ? 'опубликована'
                  : g.status === 'draft'
                    ? 'черновик'
                    : 'архив'}
                , версия {g.version}
              </option>
            ))}
          </select>
        )}

        {graph && !editing && <Badge value={graph.status} />}
      </div>

      {editing ? (
        <>
          <div className="toolbar">
            <select
              aria-label="Район схемы"
              value={district}
              disabled={nodes.length > 0}
              onChange={(e) => setDistrict(e.target.value)}
            >
              {districts.data?.items.map((d) => (
                <option key={d.id} value={d.id}>
                  {d.name}
                </option>
              ))}
            </select>

            <select
              aria-label="Добавить объект на схему"
              value={asset}
              onChange={(e) => setAsset(e.target.value)}
            >
              <option value="">Выберите объект</option>
              {assets.data?.items
                .filter((a) => a.district_id === district && !nodes.some((n) => n.id === a.id))
                .map((a) => (
                  <option key={a.id} value={a.id}>
                    {a.designation}
                  </option>
                ))}
            </select>

            <button
              disabled={!asset}
              onClick={() => {
                setNodes((ns) => [
                  ...ns,
                  {
                    id: asset,
                    position: {
                      x: 80 + (ns.length % 3) * 220,
                      y: 70 + Math.floor(ns.length / 3) * 120,
                    },
                    data: { label: assets.data?.items.find((a) => a.id === asset)?.designation },
                  },
                ]);
                setAsset('');
              }}
            >
              Добавить на схему
            </button>
          </div>

          <p className="muted">
            Соединяйте точки объектов, чтобы создать связь. Перетаскивайте объекты; Delete удаляет
            выбранный объект или связь.
          </p>

          <div className="network">
            <ReactFlow
              nodes={nodes}
              edges={edges}
              onNodesChange={(c) => setNodes((n) => applyNodeChanges(c, n))}
              onEdgesChange={(c) => setEdges((e) => applyEdgeChanges(c, e))}
              onConnect={(c) => setEdges((e) => addEdge({ ...c, type: 'smoothstep' }, e))}
              fitView
            >
              <Background gap={24} />
              <Controls />
            </ReactFlow>
          </div>

          <div className="actions" style={{ marginTop: 16 }}>
            <button className="primary" disabled={save.pending || !nodes.length} onClick={store}>
              Сохранить черновик
            </button>
            <button onClick={() => setEditing(false)}>Отменить редактирование</button>
          </div>
        </>
      ) : (
        <Network
          assets={assets.data?.items || []}
          graph={graph}
          telemetry={telemetry.data?.items || []}
        />
      )}

      <ErrorMessage error={save.error} />
      {!editing && graph?.status === 'draft' && can('engineer') && (
        <button
          className="primary"
          style={{ marginTop: 16 }}
          disabled={save.pending}
          onClick={() =>
            save.run(() => post(`/api/topology/${graph.id}/publish`, { version: graph.version }))
          }
        >
          Опубликовать схему
        </button>
      )}

      {!editing && graph && (
        <section className="panel" style={{ marginTop: 24 }}>
          <h3>Предполагаемые отключения</h3>
          <form
            onSubmit={(e) => {
              e.preventDefault();
              save.run(async () =>
                setImpact(
                  await post(`/api/topology/${graph.id}/impact`, {
                    disabled_asset_ids: impactAsset ? [impactAsset] : [],
                  }),
                ),
              );
            }}
          >
            <label>
              Вывести объект из схемы
              <select value={impactAsset} onChange={(e) => setImpactAsset(e.target.value)}>
                <option value="">Все объекты включены</option>
                {assets.data?.items
                  .filter((a) => graph.nodes.some((n: Row) => n.id === a.id))
                  .map((a) => (
                    <option key={a.id} value={a.id}>
                      {a.designation}
                    </option>
                  ))}
              </select>
            </label>

            <button disabled={save.pending}>Рассчитать связность</button>
          </form>

          {impact && (
            <p role="status" style={{ marginTop: 16 }}>
              Потребители без связи с источником:{' '}
              {(impact.disconnected_consumers || [])
                .map((id: string) => assets.data?.items.find((a) => a.id === id)?.designation || id)
                .join(', ') || 'нет'}
            </p>
          )}

          <small className="muted">
            Расчёт учитывает связи графа. Электрический режим и безопасность переключений проверяет
            ответственный специалист.
          </small>
        </section>
      )}

      <p className="muted" style={{ marginTop: 18 }}>
        Физические связи и полученные измерения показаны отдельно. Программа переключений не
        изменяет наблюдаемое состояние.
      </p>
    </>
  );
}
