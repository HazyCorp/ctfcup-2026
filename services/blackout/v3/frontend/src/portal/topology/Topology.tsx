import { useCurrentTelemetry } from '../shared/current-telemetry';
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
import { ApiError, useApi } from '../../api';
import { Badge, ErrorMessage } from '../../ui';
import { useArchivePage, useRows, useSave } from '../shared/queries';
import { type Row } from '../shared/types';
import { heading } from '../shared/heading';
import { ArchivePages, Loading } from '../shared/Loading';
import { graphEdges, Network } from '../overview/Network';

export function Topology({ can }: { can: (r: string) => boolean }) {
  const { api, post } = useApi();
  const [publishedOnly, setPublishedOnly] = useState(false);
  const published = useRows('topology?status=published&limit=1');
  const q = useArchivePage(publishedOnly ? 'topology?status=published' : 'topology'),
    assets = useRows('assets'),
    districts = useRows('districts'),
    telemetry = useCurrentTelemetry();

  const [selected, setSelected] = useState(''),
    [draft, setDraft] = useState<{ id: string; version: number } | 'new' | null>(null),
    [district, setDistrict] = useState(''),
    [nodes, setNodes] = useState<Node[]>([]),
    [edges, setEdges] = useState<Edge[]>([]),
    [asset, setAsset] = useState(''),
    [impactAsset, setImpactAsset] = useState(''),
    [impact, setImpact] = useState<Row>();

  const save = useSave();

  const [conflict, setConflict] = useState(false);
  const current = q.previousPage ? [] : published.data?.items || [];
  const currentIds = new Set(current.map((g) => g.id));
  const recent = q.data?.items || [];
  const graphs = [...current, ...recent.filter((g) => !currentIds.has(g.id))];
  const graph =
    graphs.find((g) => g.id === selected) || graphs.find((g) => g.status === 'published') || graphs[0];

  function start(fresh: boolean) {
    if (!fresh && graph?.status !== 'draft') return;
    if (!fresh) setSelected(graph.id);
    setDraft(fresh ? 'new' : { id: graph.id, version: graph.version });
    setConflict(false);
    setAsset('');
    setDistrict(fresh ? districts.data?.items[0]?.id || '' : graph.district_id);
    setNodes(
      fresh
        ? []
        : (graph?.nodes || []).map((n: Row) => ({
            id: n.id,
            position: { x: n.x, y: n.y },
            data: { label: assets.data?.items.find((a) => a.id === n.id)?.designation || 'Объект' },
          })),
    );
    setEdges(fresh ? [] : graphEdges(graph.edges || []));
  }

  async function store() {
    if (!draft || conflict || save.pending) return;
    await save.run(async () => {
      try {
        const path = draft === 'new' ? '/api/topology' : `/api/topology/${draft.id}`;
        const saved = await api<Row>(path, {
          method: draft === 'new' ? 'POST' : 'PUT',
          body: JSON.stringify({
            district_id: district,
            nodes: nodes.map((n) => ({ id: n.id, x: n.position.x, y: n.position.y })),
            edges: edges.map((e) => ({ id: e.id, source: e.source, target: e.target })),
            ...(draft === 'new' ? {} : { version: draft.version }),
          }),
        });
        if (draft === 'new') {
          q.firstPage();
          setPublishedOnly(false);
        }
        setSelected(saved.id);
        setDraft(null);
      } catch (e) {
        if (draft === 'new' || !(e instanceof ApiError) || e.status !== 409) throw e;
        setConflict(true);
      }
    });
  }

  return (
    <>
      {heading(
        'Схема сети',
        !draft && can('engineer') && (
          <div className="actions">
            <button onClick={() => start(true)}>Новый черновик</button>
            {graph?.status === 'draft' && (
              <button onClick={() => start(false)}>Редактировать</button>
            )}
          </div>
        ),
      )}

      <Loading q={q} />
      <ErrorMessage error={published.error} />
      <div className="toolbar">
        {!draft && (
          <label>
            <input
              type="checkbox"
              checked={publishedOnly}
              onChange={(e) => {
                setPublishedOnly(e.target.checked);
                setSelected('');
              }}
            />
            Только опубликованные
          </label>
        )}
        {!draft && (
          <select
            aria-label="Версия схемы"
            style={{ maxWidth: 430 }}
            value={graph?.id || ''}
            onChange={(e) => setSelected(e.target.value)}
          >
            {graphs.map((g) => (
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

        {graph && !draft && <Badge value={graph.status} />}
      </div>

      {!draft && <ArchivePages query={q} label="Страницы версий схемы" />}

      {draft ? (
        <>
          <div className="toolbar">
            <select
              aria-label="Район схемы"
              value={district}
              disabled={draft !== 'new' || nodes.length > 0}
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

          {conflict && (
            <p role="alert">
              Схема изменилась. Ваши правки остались в редакторе. Отмените редактирование,
              чтобы открыть актуальную версию.
            </p>
          )}
          <div className="actions" style={{ marginTop: 16 }}>
            <button
              className="primary"
              disabled={save.pending || conflict || !nodes.length}
              onClick={store}
            >
              Сохранить черновик
            </button>
            <button disabled={save.pending} onClick={() => setDraft(null)}>
              Отменить редактирование
            </button>
          </div>
        </>
      ) : (
        <Network
          assets={assets.data?.items || []}
          graph={graph}
          telemetry={telemetry}
        />
      )}

      <ErrorMessage error={save.error} />
      {!draft && graph?.status === 'draft' && can('engineer') && (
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

      {!draft && graph && !graph.invalid_graph && (
        <section className="panel" style={{ marginTop: 24 }}>
          <h3>Предполагаемые отключения</h3>
          <form
            onSubmit={(e) => {
              e.preventDefault();
              save.run(async () =>
                setImpact({
                  ...await post(`/api/topology/${graph.id}/impact`, {
                    disabled_asset_ids: impactAsset ? [impactAsset] : [],
                  }),
                  graphId: graph.id,
                  graphVersion: graph.version,
                }),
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

          {impact && impact.graphId === graph.id && impact.graphVersion === graph.version && (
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
