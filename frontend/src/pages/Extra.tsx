import { useState } from 'react';
import { useDefs, useGet, useSend } from '../api';
import { day, editNumber } from '../format';
import { Dropdown } from '../select';
import { Card, ConfirmButton, Facts, type FieldSpec, FormPage, Loaded, Page, Row, useSub, type Values } from '../ui';

export type Entity = 'TASK' | 'PROJECT' | 'TICKET' | 'CUSTOMER' | 'DEVICE' | 'PERSON' | 'CONTRACT' | 'ARTICLE';
export interface CustomField { id: number; entity: Entity; name: string; kind: 'TEXT' | 'NUMBER' | 'DATE' | 'CHOICE' | 'CHECK'; choices: string[]; typeIds: number[]; required: boolean; sort: number; active: boolean; used: boolean }
interface FieldValue { field: CustomField; value: string | null }
const KIND: Record<CustomField['kind'], string> = { TEXT: 'Yazı', NUMBER: 'Sayı', DATE: 'Tarih', CHOICE: 'Listeden seçim', CHECK: 'Evet / hayır' };
const show = (v: FieldValue) => (v.value == null ? null : v.field.kind === 'DATE' ? day(v.value) : v.field.kind === 'CHECK' ? (v.value === 'true' ? 'Evet' : 'Hayır') : v.field.kind === 'NUMBER' ? editNumber(Number(v.value)) : v.value);

/** Firmanın eklediği alanlar. Hiç alan tanımlı değilse hiçbir şey göstermez. */
export function ExtraCard({ entity, id, readOnly }: { entity: Entity; id: number; readOnly?: boolean }) {
  const q = useGet<FieldValue[]>(`/extra/${entity}/${id}`);
  const send = useSend('Bilgiler kaydedildi');
  const [edit, setEdit] = useState(false);
  if (!q.data?.length) return null;
  const rows = q.data;
  if (edit) return <ExtraForm rows={rows} busy={send.isPending} onClose={() => setEdit(false)} onSave={(v) => send.mutate({ path: `/extra/${entity}/${id}`, method: 'PUT', body: v }, { onSuccess: () => setEdit(false) })} />;
  const missing = rows.filter((v) => v.field.required && v.field.active && v.value == null);
  return <Card title="Ek bilgiler" action={!readOnly && <button className="btn small" onClick={() => setEdit(true)}>{missing.length ? 'Doldur' : 'Düzenle'}</button>}>
    {missing.length > 0 && <p className="form-error">Doldurulmalı: {missing.map((v) => v.field.name).join(', ')}</p>}
    <Facts items={rows.map((v) => [v.field.name, show(v) ?? '–'])} /></Card>;
}

/** Kart içinde düzenlenir; sayfadaki diğer kaydedilmemiş bilgiler kaybolmaz. */
function ExtraForm({ rows, busy, onSave, onClose }: { rows: FieldValue[]; busy: boolean; onSave: (v: { fieldId: number; value: string | null }[]) => void; onClose: () => void }) {
  const [v, setV] = useState<Record<number, string>>(() => Object.fromEntries(rows.map((r) => [r.field.id, r.field.kind === 'NUMBER' && r.value ? editNumber(Number(r.value)) : (r.value ?? '')])));
  return <Card title="Ek bilgiler"><div className="pad stack">
    {rows.map(({ field: f }) => {
      const id = `x${f.id}`;
      const set = (x: string) => setV({ ...v, [f.id]: x });
      if (f.kind === 'CHECK') return <label className="check" key={f.id}><input type="checkbox" checked={v[f.id] === 'true'} onChange={(e) => set(String(e.target.checked))} /><span>{f.name}</span></label>;
      return <div className="field" key={f.id}><label htmlFor={id}>{f.name}{f.required && ' *'}</label>{f.kind === 'CHOICE'
        ? <Dropdown id={id} label={f.name} value={v[f.id] || null} onChange={(x) => set(String(x))} options={[...(f.required ? [] : [{ id: '', label: 'Boş bırak' }]), ...f.choices.map((c) => ({ id: c, label: c }))]} />
        : <input id={id} type={f.kind === 'DATE' ? 'date' : 'text'} inputMode={f.kind === 'NUMBER' ? 'decimal' : undefined} value={v[f.id]} onChange={(e) => set(e.target.value)} />}</div>;
    })}
    <div className="actions"><button className="btn" onClick={onClose}>Vazgeç</button><button className="btn primary" disabled={busy} onClick={() => onSave(rows.map(({ field: f }) => ({ fieldId: f.id, value: f.kind === 'NUMBER' ? v[f.id].replace(/\./g, '').replace(',', '.') : v[f.id] })))}>Kaydet</button></div>
  </div></Card>;
}

/** Ayarlarda özel alan listesi. */
export function FieldList({ entity, title, admin }: { entity: Entity; title: string; admin: boolean }) {
  const q = useGet<CustomField[]>('/lookup/fields');
  const [, open] = useSub();
  const rows = (q.data ?? []).filter((f) => f.entity === entity);
  return <Card title={title} sub="Kendi bilgi alanlarınız, kayıtta Ek bilgiler bölümünde çıkar" action={admin && <button className="btn small" onClick={() => open(`alan:${entity}:yeni`)}>Ekle</button>}>
    {rows.map((f) => <Row key={f.id} onClick={admin ? () => open(`alan:${entity}:${f.id}`) : undefined} faded={!f.active} title={f.name} sub={[KIND[f.kind], f.required && 'Zorunlu', f.choices.join(', '), !f.active && 'Pasif'].filter(Boolean).join('. ')} right={admin && '›'} />)}
    {!rows.length && <p className="muted">Eklenmedi. Örneğin poz no, parsel, poliçe no gibi.</p>}
  </Card>;
}

export function FieldForm({ entity, id, onClose }: { entity: Entity; id: string; onClose: () => void }) {
  const q = useGet<CustomField[]>('/lookup/fields');
  const types = useDefs(entity === 'TICKET' ? 'TICKET_TYPE' : entity === 'CONTRACT' ? 'CONTRACT_TYPE' : entity === 'ARTICLE' ? 'KB_TOPIC' : entity === 'CUSTOMER' ? 'CUSTOMER_SOURCE' : 'TASK_TYPE');
  const send = useSend('Alan kaydedildi');
  if (!q.data || !types.ready) return <Page title="Alan" onBack={onClose}><Loaded q={q}>{() => null}</Loaded></Page>;
  const own = q.data.filter((f) => f.entity === entity);
  const f = own.find((x) => String(x.id) === id);
  const typed = entity === 'TASK' || entity === 'TICKET' || entity === 'CONTRACT' || entity === 'ARTICLE' || entity === 'CUSTOMER';
  const fields: FieldSpec[] = [
    { name: 'name', label: 'Alanın adı', required: true }, { name: 'kind', label: 'Ne girilecek?', type: 'select', options: Object.entries(KIND).map(([value, label]) => ({ value, label })) },
    { name: 'choices', label: 'Seçenekler', type: 'area', required: true, hint: 'Her satıra bir seçenek yazın.', show: (v) => v.kind === 'CHOICE' },
    ...(typed ? [{ name: 'typeIds', label: entity === 'TICKET' ? 'Hangi servis türlerinde?' : entity === 'CONTRACT' ? 'Hangi sözleşme türlerinde?' : entity === 'CUSTOMER' ? 'Hangi edinme şekillerinde?' : entity === 'ARTICLE' ? 'Hangi yazı türlerinde?' : 'Hangi iş türlerinde?', type: 'multi' as const, pick: types.active.map((t) => ({ id: t.id, label: t.name })), hint: 'Boş bırakırsanız hepsinde çıkar.' }] : []),
    { name: 'required', label: 'Zorunlu', type: 'check' }, { name: 'sort', label: 'Sırası', type: 'int', required: true }, { name: 'active', label: 'Aktif', type: 'check', hint: 'Pasif alan yeni kayıtlarda çıkmaz, dolu olanlarda görünür.' },
  ];
  return <FormPage title={f ? f.name : 'Yeni alan'} busy={send.isPending} onClose={onClose} fields={fields} initial={f ? { ...f, choices: f.choices.join('\n') } : { kind: 'TEXT', sort: own.length + 1, active: true }}
    extra={f && !f.used && <div className="actions"><ConfirmButton className="btn danger" label="Alanı sil" confirm="Sil" question={`"${f.name}" alanı silinsin mi?`} onConfirm={() => send.mutate({ path: `/definitions/fields/${f.id}`, method: 'DELETE' }, { onSuccess: onClose })} /></div>}
    onSubmit={(v: Values) => send.mutate({ path: f ? `/definitions/fields/${f.id}` : '/definitions/fields', method: f ? 'PUT' : 'POST', body: { ...v, entity, typeIds: v.typeIds ?? [], choices: v.kind === 'CHOICE' ? String(v.choices ?? '').split('\n').map((x) => x.trim()).filter(Boolean) : [] } }, { onSuccess: onClose })} />;
}

/**
 * Sayfalı listeler için: firmanın tanımladığı alanlar süzgeç ve gruplama seçeneği olur, değerler sayfayla birlikte sunucudan gelir (usePage'in extras'ı).
 * params sunucuya süzgeç olarak gider ("x12=Değer"); bütün kayıtların alan değerleri indirilmez.
 */
export function useExtraFields(entity: Entity, enabled = true) {
  const fields = (useGet<CustomField[]>('/lookup/fields', enabled).data ?? []).filter((x) => x.entity === entity && x.active);
  const [picked, setPicked] = useState<Record<number, string>>({});
  type Values = Record<number, Record<number, string>>;
  const text = (x: CustomField, v: string | null | undefined) => (v == null ? '' : x.kind === 'CHECK' ? (v === 'true' ? 'Evet' : 'Hayır') : x.kind === 'DATE' ? day(v) : v);
  const pickable = fields.filter((x) => x.kind === 'CHOICE' || x.kind === 'CHECK');
  const field = (by: string) => (by.startsWith('x') ? fields.find((y) => `x${y.id}` === by) : undefined);
  return {
    params: Object.fromEntries(pickable.filter((x) => picked[x.id]).map((x) => [`x${x.id}`, picked[x.id]])) as Record<string, string>,
    groups: pickable.map((x) => ({ label: x.name, value: picked[x.id] ?? '', onChange: (v: string) => setPicked((p) => ({ ...p, [x.id]: v })),
      options: [['', 'Tümü'], ...(x.kind === 'CHECK' ? [['true', 'Evet'], ['false', 'Hayır']] : x.choices.map((c) => [c, c]))] as [string, string][] })),
    groupOptions: pickable.map((x): [string, string] => [`x${x.id}`, `${x.name} alanına göre`]),
    /** by "x<alan no>" ise kaydın o alandaki değeri (grup başlığı); değilse null. */
    groupOf: (by: string, id: number, values: Values) => { const x = field(by); return x ? text(x, values[id]?.[x.id]) || 'Boş' : null; },
    /** Sunucunun grup sayılarındaki anahtar: alanın ham değeri. */
    rawOf: (by: string, id: number, values: Values) => { const x = field(by); return x ? values[id]?.[x.id] ?? '' : null; },
    columns: (values: Values) => fields.map((x) => ({ head: x.name, cell: (r: { id: number }) => text(x, values[r.id]?.[x.id]), text: (r: { id: number }) => text(x, values[r.id]?.[x.id]) })),
  };
}

/**
 * Firmanın tanımladığı alanları bir listede kullanılır yapar: seçimli alanlar süzgeç ve gruplama seçeneği, bütün alanlar sütun olur.
 * Yalnızca ofis kullanıcısında çalışır; alan tanımlı değilse hiçbir şey eklemez.
 */
export function useExtraList(entity: Entity, enabled = true) {
  const fields = (useGet<CustomField[]>('/lookup/fields', enabled).data ?? []).filter((x) => x.entity === entity && x.active);
  const values = useGet<{ entityId: number; fieldId: number; value: string }[]>(`/extra/${entity}`, enabled && fields.length > 0).data ?? [];
  const [picked, setPicked] = useState<Record<number, string>>({});
  const of = (id: number, fieldId: number) => values.find((v) => v.entityId === id && v.fieldId === fieldId)?.value ?? null;
  const text = (x: CustomField, v: string | null) => (v == null ? '' : x.kind === 'CHECK' ? (v === 'true' ? 'Evet' : 'Hayır') : x.kind === 'DATE' ? day(v) : v);
  const pickable = fields.filter((x) => x.kind === 'CHOICE' || x.kind === 'CHECK');
  return {
    groups: pickable.map((x) => ({ label: x.name, value: picked[x.id] ?? '', onChange: (v: string) => setPicked((p) => ({ ...p, [x.id]: v })),
      options: [['', 'Tümü'], ...(x.kind === 'CHECK' ? [['true', 'Evet'], ['false', 'Hayır']] : x.choices.map((c) => [c, c]))] as [string, string][] })),
    test: (id: number) => pickable.every((x) => !picked[x.id] || of(id, x.id) === picked[x.id]),
    groupOptions: pickable.map((x): [string, string] => [`x${x.id}`, `${x.name} alanına göre`]),
    /** by "x<alan no>" ise kaydın o alandaki değeri; değilse null. */
    groupOf: (by: string, id: number) => { const x = by.startsWith('x') ? fields.find((y) => `x${y.id}` === by) : undefined; return x ? text(x, of(id, x.id)) || 'Boş' : null; },
    columns: fields.map((x) => ({ head: x.name, cell: (r: { id: number }) => text(x, of(r.id, x.id)), text: (r: { id: number }) => text(x, of(r.id, x.id)), sort: (r: { id: number }) => text(x, of(r.id, x.id)) })),
  };
}
