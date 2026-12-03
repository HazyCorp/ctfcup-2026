import { stale, type useCurrentTelemetry } from '../shared/current-telemetry';
import { useState } from 'react';
import { ReactFlow, Background, Controls, type Node, type Edge } from '@xyflow/react';
import { Empty } from '../../ui';
import { type Row } from '../shared/types';
import { AssetDetail } from '../assets/AssetDetail';

export function graphEdges(edges: Row[]): Edge[] {
  return edges.map(({ id, source, target }) => ({ id, source, target, type: 'smoothstep' }));
}

export function Network({
  assets,
  graph,
  telemetry,
}: {
  assets: Row[];
  graph?: Row;
  telemetry: ReturnType<typeof useCurrentTelemetry>;
}) {
  const [selected, setSelected] = useState<string>();
  const page = telemetry.page;
  const byAsset = new Map<string, Row[]>();
  for (const row of page?.items || []) {
    const entries = byAsset.get(row.asset_id);
    if (entries) entries.push(row);
    else byAsset.set(row.asset_id, [row]);
  }
  const labels: Record<string, string> = {
    good: 'достоверно', uncertain: 'сомнительно', bad: 'плохое качество', invalid: 'недействительно',
  };
  const nodes: Node[] = (graph?.nodes || []).map((n: Row) => {
    const asset = assets.find((a) => a.id === n.id);
    const rows = byAsset.get(n.id) || [];
    const incomplete = page?.truncated && n.id >= page.items.at(-1)?.asset_id;
    const warning = rows.some((r) => r.quality !== 'good');
    const old = rows.some((r) => stale(r, telemetry.now));
    const unknown = !telemetry.available || incomplete || !rows.length;
    return {
      id: n.id,
      position: { x: n.x, y: n.y },
      data: {
        label: (
          <>
            <strong data-asset-id={n.id} data-sequence={telemetry.available ? rows[0]?.sequence ?? '' : ''}>
              {asset?.designation || rows[0]?.designation || n.id}
            </strong>
            {telemetry.available && rows.map((r) => (
              <div key={r.source_id}>
                <small>{r.source_id} · {r.value} {r.unit} · {labels[r.quality] || r.quality}
                  {stale(r, telemetry.now) && ' · устарело'}
                </small>
              </div>
            ))}
            {!telemetry.available && <div><small>{telemetry.loading ? 'Загрузка измерений…' : 'Телеметрия недоступна'}</small></div>}
            {telemetry.available && incomplete && <div><small>Показана часть измерений сети</small></div>}
            {telemetry.available && !incomplete && !rows.length && <div><small>Нет измерений</small></div>}
          </>
        ),
      },
      style: {
        borderColor: !telemetry.available ? '#8595a0' : warning ? '#b8463b' : old ? '#b66a12' : unknown ? '#8595a0' : '#16745c',
        minWidth: 160,
      },
    };
  });
  const edges = graphEdges(graph?.edges || []);

  return !graph ? (
    <Empty>Опубликованной схемы пока нет. Создайте черновик в разделе «Схема сети».</Empty>
  ) : (
    <>
      {graph.invalid_graph && (
        <p role="alert">
          Проверьте идентификаторы узлов и связей. Для расчёта отключений нужна исправленная схема.
        </p>
      )}
      <div className="network">
        <ReactFlow
          nodes={nodes}
          edges={edges}
          fitView
          nodesDraggable={false}
          nodesConnectable={false}
          onNodeClick={(_, node) => setSelected(node.id)}
        >
          <Background gap={24} />
          <Controls showInteractive={false} />
        </ReactFlow>
      </div>

      <div className="toolbar" style={{ marginTop: 12 }}>
        <span className="badge green">Достоверные данные</span>
        <span className="badge amber">Устаревшие данные</span>
        <span className="badge">Нет измерений</span>
        <span className="muted">Нажмите на объект, чтобы открыть паспорт.</span>
      </div>

      {selected && <AssetDetail id={selected} close={() => setSelected(undefined)} />}
    </>
  );
}
