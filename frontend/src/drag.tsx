import { type DragEvent, useState } from 'react';

/**
 * Panoda sürükle bırak. Kartın bırakılacağı yer çizgiyle, sütun üst kenarındaki renkle gösterilir.
 * before: kartın önüne geleceği kartın id'si; null ise sütunun sonu.
 */
export function useDrag<L extends string | number>(onDrop: (id: number, lane: L, before: number | null) => void) {
  const [drag, setDrag] = useState<number | null>(null);
  const [at, setAt] = useState<{ lane: L; before: number | null } | null>(null);
  const end = () => { setDrag(null); setAt(null); };
  const over = (e: DragEvent<HTMLElement>, lane: L, ordered: boolean) => {
    if (drag == null) return;
    e.preventDefault();
    e.dataTransfer.dropEffect = 'move';
    const cards = [...e.currentTarget.querySelectorAll<HTMLElement>('[data-card]')].filter((c) => Number(c.dataset.card) !== drag);
    const next = ordered ? cards.find((c) => { const r = c.getBoundingClientRect(); return e.clientY < r.top + r.height / 2; }) : cards[0];
    const before = next ? Number(next.dataset.card) : null;
    if (at?.lane !== lane || at.before !== before) setAt({ lane, before });
  };
  return {
    active: at?.lane ?? null,
    /** ordered false ise sütun kendi sırasını belirler, kart hep en üste gelir. */
    lane: (lane: L, ordered = true) => ({
      onDragEnter: (e: DragEvent<HTMLElement>) => over(e, lane, ordered),
      onDragOver: (e: DragEvent<HTMLElement>) => over(e, lane, ordered),
      // Komşu sütuna geçerken onun girişi daha önce gelir; yalnızca bu sütunun işareti silinir
      onDragLeave: (e: DragEvent<HTMLElement>) => { if (!e.currentTarget.contains(e.relatedTarget as Node | null)) setAt((x) => (x?.lane === lane ? null : x)); },
      onDrop: (e: DragEvent<HTMLElement>) => {
        e.preventDefault();
        if (drag != null) onDrop(drag, lane, at?.lane === lane ? at.before : null);
        end();
      },
    }),
    card: (id: number) => ({
      draggable: true, 'data-card': id, 'data-dragging': drag === id ? '' : undefined, onDragEnd: end,
      onDragStart: (e: DragEvent) => {
        e.dataTransfer.effectAllowed = 'move';
        e.dataTransfer.setData('text/plain', String(id));
        setTimeout(() => setDrag(id)); // hemen değişirse Chrome sürüklemeyi iptal edebilir
      },
    }),
    line: (lane: L, before: number | null) => at?.lane === lane && at.before === before && <i className="drop-line" aria-hidden="true" />,
  };
}
