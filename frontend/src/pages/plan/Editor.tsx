import { type ReactNode, useEffect, useRef, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { api, useSend } from '../../api';
import { day, num } from '../../format';
import { toast } from '../../toast';
import { Card, ConfirmButton, FormPage, Page, Row, Stat, useSub, Tabs } from '../../ui';
import { daysBetween, type Finding, type Suggestion } from './types';

const LEVEL = { ERROR: ['Yanlış', 'red'], WARN: ['Riskli', 'amber'], INFO: ['Bilgi', 'blue'] } as const;
interface Dto<D> { id: number; version: number; parentId: number | null; name: string; parentFinish: string | null; data: D }
interface Result { start: string | null; finish: string | null; totalEffort: number; workDays: number; findings: Finding[] }
export interface Ctx<D, R> { data: D; result: R | null; change: (d: D) => void; sub: string | null; open: (v: string | null) => void }

/** Kaba ve detaylı planın ortak editörü: canlı hesap, geri al, kaydet, senaryo, öneriler. */
export function PlanEditor<D, R extends Result>({ plan, base, calculatePath, suggestPath, pathOf, kind, itemName, empty, tabs, subPage, summary, actions, children }: {
  plan: Dto<D>; base: string; calculatePath: string; suggestPath: string; pathOf: (id: number) => string; kind: string; itemName: (d: D, key: string) => string | undefined;
  empty: (d: D) => boolean; tabs: [string, string][]; subPage: (c: Ctx<D, R>) => ReactNode; summary: (c: Ctx<D, R>) => ReactNode; actions?: (dirty: boolean) => ReactNode;
  children: (tab: string, c: Ctx<D, R>) => ReactNode;
}) {
  const navigate = useNavigate();
  const [params, setParams] = useSearchParams();
  const [sub, open] = useSub();
  const [data, setData] = useState(plan.data);
  const [undo, setUndo] = useState<D[]>([]);
  const [result, setResult] = useState<R | null>(null);
  const [savedFinish, setSavedFinish] = useState<string | null>(null);
  const [tips, setTips] = useState<Suggestion<D>[] | null>(null);
  const [searching, setSearching] = useState(false);
  const [allFindings, setAll] = useState(false);
  const seq = useRef(0);
  const send = useSend<Dto<D>>('Plan kaydedildi');
  const dirty = undo.length > 0;
  const tab = params.get('t') ?? (empty(data) ? tabs[1][0] : tabs[0][0]);
  const go = (t: string) => setParams({ t }, { replace: true });

  const change = (next: D) => {
    setUndo((u) => [...u.slice(-49), data]);
    setData(next);
    setTips(null);
  };
  useEffect(() => {
    const mine = ++seq.current;
    const timer = setTimeout(() => {
      api<R>(calculatePath, 'POST', data)
        .then((r) => {
          if (mine !== seq.current) return; // daha yeni bir hesap yolda
          setResult(r);
          if (data === plan.data) setSavedFinish(r.finish);
        })
        .catch((e: Error) => mine === seq.current && toast(e.message, true));
    }, data === plan.data ? 0 : 250);
    return () => clearTimeout(timer);
  }, [data, plan.data, calculatePath]);
  useEffect(() => {
    if (!dirty) return;
    const warn = (e: BeforeUnloadEvent) => e.preventDefault();
    window.addEventListener('beforeunload', warn);
    return () => window.removeEventListener('beforeunload', warn);
  }, [dirty]);

  const ctx: Ctx<D, R> = { data, result, change, sub, open };
  const save = (name = plan.name, done?: () => void) => send.mutate({ path: `${base}/${plan.id}`, method: 'PUT', body: { version: plan.version, name, data } }, { onSuccess: done });
  const search = async () => {
    setSearching(true);
    try {
      setTips(await api<Suggestion<D>[]>(suggestPath, 'POST', data));
    } catch (e) {
      toast((e as Error).message, true);
    } finally {
      setSearching(false);
    }
  };

  if (sub === 'ad') return <FormPage title="Planın adı" busy={send.isPending} onClose={() => open(null)} initial={{ name: plan.name }} fields={[{ name: 'name', label: 'Ad', required: true }]} onSubmit={(v) => save(v.name, () => open(null))} />;
  if (sub === 'senaryo')
    return <FormPage title="Senaryo oluştur" sub={plan.name} submit="Oluştur" busy={send.isPending} onClose={() => open(null)}
      fields={[{ name: 'name', label: 'Senaryo adı', required: true, hint: dirty ? 'Kaydetmediğiniz değişiklikler senaryoya geçer, ana plan kayıtlı haliyle kalır.' : 'Ana plan olduğu gibi kalır, değişiklikleri kopyada denersiniz.' }]}
      onSubmit={(v) => send.mutate({ path: `${base}/${plan.id}/copy`, body: v }, {
        onSuccess: (p) => {
          if (dirty) send.mutate({ path: `${base}/${p.id}`, method: 'PUT', body: { version: p.version, name: p.name, data } }, { onSuccess: () => navigate(pathOf(p.id), { replace: true }) });
          else navigate(pathOf(p.id), { replace: true });
        },
      })} />;
  const page = sub && subPage(ctx);
  if (page) return <>{page}</>;

  const reference = plan.parentFinish ?? savedFinish;
  const diff = reference && result?.finish ? daysBetween(reference, result.finish) : 0;
  const findings = result?.findings ?? [];
  return (
    <Page title={plan.name} sub={kind} back="/planlar" action={<><button className="btn small quiet" onClick={() => open('ad')}>Adını değiştir</button><button className="btn small" data-view onClick={() => window.print()}>Yazdır</button>{actions?.(dirty)}</>}>
      <div className="stats">
        <Stat label="Bitiş" value={day(result?.finish ?? null)} hint={result?.start && `${day(result.start)} başlangıç`} />
        <Stat label={plan.parentFinish ? 'Ana plana göre' : 'Kayıtlı hale göre'} value={!reference ? '–' : diff === 0 ? 'Aynı' : `${Math.abs(diff)} gün ${diff < 0 ? 'erken' : 'geç'}`} alert={diff > 0} />
        <Stat label="İş günü" value={num(result?.workDays ?? 0)} />
        <Stat label="Toplam iş" value={`${num(result?.totalEffort ?? 0)} adam-gün`} />
      </div>
      <div className="no-print"><Tabs value={tab} onChange={go} options={tabs.map(([k, l]): [string, string, number?] => [k, l, k === tabs[0][0] && findings.length ? findings.length : undefined])} /></div>
      {tab === tabs[0][0] ? (empty(data) ? <div className="card hint"><p>Henüz iş girilmedi.</p><button className="btn primary" onClick={() => go(tabs[1][0])}>İşleri gir</button></div> : (
        <>
          <div className="grid two">
            <Card title="Plan kontrolü" sub="Programın bulduğu yanlış ve riskli yerler">
              {findings.length === 0 ? <p className="muted">{result ? 'Sorun görünmüyor.' : 'Hesaplanıyor…'}</p> : (allFindings ? findings : findings.slice(0, 5)).map((f, i) => (
                <div className="finding" key={i}><span className={`badge ${LEVEL[f.level][1]}`}>{LEVEL[f.level][0]}</span><span>{f.item && <b>{itemName(data, f.item)}: </b>}{f.text}</span></div>
              ))}
              {findings.length > 5 && <p><button className="btn small" onClick={() => setAll(!allFindings)}>{allFindings ? 'Daha az göster' : `${findings.length - 5} bulgu daha`}</button></p>}
            </Card>
            <Card title="Nasıl daha erken biter?" sub="Program seçenekleri tek tek dener, kazandırdığı güne göre sıralar">
              {!tips ? <p className="no-print"><button className="btn" disabled={searching} onClick={search}>{searching ? 'Deneniyor…' : 'Seçenekleri dene'}</button></p>
                : tips.length === 0 ? <p className="muted">Denenen seçeneklerin hiçbiri bitişi öne almıyor.</p> : tips.map((t, i) => (
                  <Row key={i} title={t.text} sub={t.gainDays > 0 ? `${t.gainDays} gün kazandırır, bitiş ${day(t.finish)}` : 'Bitiş değişmez'} right={<button className="btn small" onClick={() => { change(t.data); toast('Denendi. Beğenmezseniz Geri al deyin.'); }}>Dene</button>} />
                ))}
            </Card>
          </div>
          {summary(ctx)}
        </>
      )) : children(tab, ctx)}
      <ConfirmButton className="btn danger small quiet no-print" label="Planı arşivle" confirm="Arşivle" question={plan.parentId ? 'Bu senaryo listeden kalkacak.' : 'Plan ve bütün senaryoları listeden kalkacak.'}
        onConfirm={() => send.mutate({ path: `${base}/${plan.id}/archive` }, { onSuccess: () => navigate('/planlar', { replace: true }) })} />
      <div className="dock">
        <button className="btn" disabled={!dirty} onClick={() => { setData(undo[undo.length - 1]); setUndo(undo.slice(0, -1)); setTips(null); }}>Geri al</button>
        <button className="btn" onClick={() => open('senaryo')}>Senaryo yap</button>
        <button className="btn primary" disabled={!dirty || send.isPending} onClick={() => save()}>{send.isPending ? 'Kaydediliyor…' : 'Kaydet'}</button>
      </div>
    </Page>
  );
}
