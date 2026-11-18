import { Background, Controls, type Edge, type Node, ReactFlow } from '@xyflow/react';
import { useState } from 'react';
import { AssetDetail } from '../pages/asset-detail';
import { type Row } from '../types';
import { Empty } from '../ui';

export function graphEdges(edges: Row[]): Edge[] {
  return edges.map(({ id, source, target }) => ({ id, source, target, type: 'smoothstep' }));
}

export function Network({
  assets,
  graph,
  telemetry = [],
}: {
  assets: Row[];
  graph?: Row;
  telemetry?: Row[];
}) {
  const [selected, setSelected] = useState<string>();
  const nodes: Node[] = (graph?.nodes || []).map((n: Row) => {
    const a = assets.find((a) => a.id === n.id);
    const t = telemetry.find((t) => t.asset_id === n.id);

    return {
      id: n.id,
      position: { x: n.x, y: n.y },
      data: {
        label: (
          <>
            <strong data-asset-id={n.id} data-sequence={t?.sequence ?? ''}>
              {a?.designation || 'Объект'}
            </strong>
            <br />
            <small>
              {t
                ? `${t.value} ${t.unit} — ${t.stale ? 'устарело' : t.quality === 'good' ? 'достоверно' : t.quality}`
                : 'Нет измерений'}
            </small>
          </>
        ),
      },
      style: {
        borderColor: !t
          ? '#8595a0'
          : t.stale
            ? '#b66a12'
            : t.quality === 'good'
              ? '#16745c'
              : '#b8463b',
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
