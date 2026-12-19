import { useState } from 'react';
import { parseNumber } from '../../format';
import { Page } from '../../ui';
import { Dropdown } from '../../select';

export interface PastedRow { name: string; group: string | null; effort: Record<string, number> }

/** Excel'den kopyalanan satırlar: ad + her aşama için adam-gün. Sayısı olmayan satır, altındakilerin faz başlığı sayılır. */
export function PastePage({ stages, count, teams, onSave, onClose }: {
  stages: { key: string; name: string }[]; count: number; teams?: { key: string; name: string }[]; onSave: (rows: PastedRow[], replace: boolean, team: string) => void; onClose: () => void;
}) {
  const [text, setText] = useState('');
  const [replace, setReplace] = useState(false);
  const [team, setTeam] = useState(teams?.[0]?.key ?? '');
  let group: string | null = null;
  const good: PastedRow[] = [];
  const bad: string[] = [];
  for (const l of text.split(/\r?\n/).filter((x) => x.trim())) {
    const cells = l.split(/\t|;/).map((x) => x.trim());
    const values = stages.map((_, i) => (cells[i + 1] ? parseNumber(cells[i + 1]) : 0));
    if (cells[0] && cells.slice(1).every((x) => !x)) group = cells[0].slice(0, 60);
    else if (!cells[0] || values.some((v) => v == null) || values.every((v) => !v)) bad.push(cells[0] || '(adsız)');
    else good.push({ name: cells[0].slice(0, 200), group, effort: Object.fromEntries(stages.map((s, i) => [s.key, values[i]!]).filter(([, v]) => (v as number) > 0)) });
  }
  const groups = [...new Set(good.map((g) => g.group).filter(Boolean))];
  return (
    <Page title="Excel'den yapıştır" onBack={onClose} narrow>
      <div className="card form">
        <p className="cell">Excel'de şu sütunları yan yana seçip kopyalayın: <b>İş adı, {stages.map((s) => s.name).join(', ')}</b>. Yalnızca adı olan satırlar faz başlığı sayılır.</p>
        <div className="cell"><textarea rows={12} aria-label="Excel satırları" value={text} placeholder={`Birinci faz\nGiriş ekranı\t${stages.map((_, i) => 5 + i).join('\t')}`} onChange={(e) => setText(e.target.value)} /></div>
        {text.trim() && <p className={`cell ${bad.length ? 'form-error' : 'muted'}`}>{good.length} iş{groups.length > 0 && `, ${groups.length} faz`} okundu{bad.length > 0 && `. ${bad.length} satır atlanacak: ${bad.slice(0, 3).join(', ')}`}</p>}
        {teams && <div className="cell field"><label htmlFor="paste-team">Ekip</label><Dropdown id="paste-team" label="Ekip" value={team} onChange={(v) => setTeam(String(v))} options={teams.map((t) => ({ id: t.key, label: t.name }))} /></div>}
        {count > 0 && <label className="check cell"><input type="checkbox" checked={replace} onChange={(e) => setReplace(e.target.checked)} /><span>Mevcut {count} işi sil, yerine bunları koy</span></label>}
      </div>
      <div className="dock"><button className="btn" onClick={onClose}>Vazgeç</button><button className="btn primary" disabled={!good.length} onClick={() => onSave(good, replace, team)}>{good.length} işi ekle</button></div>
    </Page>
  );
}
