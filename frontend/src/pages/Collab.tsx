import { useRef, useState } from 'react';
import { api, type FileRow, type CommentRow, type Me, useGet, useSend, isOffice } from '../api';
import { moment } from '../format';
import { Avatar } from '../inline';
import { toast } from '../toast';
import { Card, ConfirmButton } from '../ui';
import { useQueryClient } from '@tanstack/react-query';

const size = (b: number) => (b > 1_048_576 ? `${(b / 1_048_576).toFixed(1).replace('.', ',')} MB` : `${Math.max(1, Math.round(b / 1024))} KB`);

/** Dosya ve fotoğraf. Telefonda kamera doğrudan açılabilir. */
export function Files({ entity, id, me }: { entity: 'TASK' | 'TICKET' | 'PURCHASE' | 'PERSON' | 'PAYMENT' | 'CUSTOMER' | 'REQUEST' | 'ASSET' | 'LEAD' | 'HELP' | 'CANDIDATE'; id: number; me: Me }) {
  const list = useGet<FileRow[]>(`/files/${entity}/${id}`);
  const client = useQueryClient();
  const send = useSend('Dosya silindi');
  const input = useRef<HTMLInputElement>(null);
  const [busy, setBusy] = useState(false);
  const upload = async (files: FileList | null) => {
    if (!files?.length) return;
    setBusy(true);
    try {
      for (const f of Array.from(files)) {
        if (f.size > 25 * 1_048_576) throw new Error(`${f.name} 25 MB'tan büyük`);
        const body = new FormData();
        body.append('file', f);
        await api(`/files/${entity}/${id}`, 'POST', body);
      }
      toast('Dosya yüklendi');
    } catch (e) {
      toast((e as Error).message, true);
    } finally {
      setBusy(false);
      if (input.current) input.current.value = '';
      client.invalidateQueries();
    }
  };
  const rows = list.data ?? [];
  const images = rows.filter((f) => /^image\/(jpeg|png|webp|gif)$/.test(f.contentType));
  return (
    <Card title="Dosyalar ve fotoğraflar" action={<button className="btn small with-icon" disabled={busy} onClick={() => input.current?.click()}><svg viewBox="0 0 24 24" width="16" height="16" aria-hidden="true"><path d="M21 12.5l-8.5 8.5a5.5 5.5 0 0 1-7.8-7.8l9-9a3.7 3.7 0 0 1 5.2 5.2l-9 9a1.8 1.8 0 0 1-2.6-2.6l8.3-8.3" fill="none" stroke="currentColor" strokeWidth="1.9" strokeLinecap="round" strokeLinejoin="round" /></svg>{busy ? 'Yükleniyor…' : 'Dosya ekle'}</button>}>
      <input ref={input} type="file" multiple hidden onChange={(e) => upload(e.target.files)} />
      {!rows.length && <p className="muted">Henüz dosya yok.</p>}
      {images.length > 0 && <div className="photos">{images.map((f) => <a key={f.id} href={`/api/files/${f.id}`} target="_blank" rel="noreferrer"><img src={`/api/files/${f.id}`} alt={f.name} loading="lazy" /></a>)}</div>}
      {rows.map((f) => (
        <div className="row" key={f.id}>
          <span className="row-main"><a className="row-title link-text" href={`/api/files/${f.id}`} target="_blank" rel="noreferrer">{f.name}</a><span className="row-sub">{size(f.size)}, {f.userName}, {moment(f.createdAt)}</span></span>
          {(f.userId === me.id || isOffice(me)) && <ConfirmButton className="btn small quiet" label="Sil" confirm="Sil" question={`${f.name} silinsin mi? Geri alınamaz.`} onConfirm={() => send.mutate({ path: `/files/${f.id}`, method: 'DELETE' })} />}
        </div>
      ))}
    </Card>
  );
}

/** Geçmişi tutulan ve not düşülebilen kayıtlar. */
export type Noted = 'SALE' | 'INVOICE' | 'CUSTOMER' | 'CONTRACT' | 'PURCHASE' | 'DEVICE' | 'CHEQUE' | 'TASK' | 'TICKET' | 'PAYMENT' | 'REQUEST' | 'ASSET' | 'BUDGET' | 'LEAD' | 'SUB' | 'RENTAL' | 'HELP' | 'PORDER' | 'MO' | 'OPENING' | 'CANDIDATE' | 'REVIEW';
/** Dosya eklenebilen kayıtlar; tahsilatta dekont, müşteride sözleşme ve eski kayıt dosyaları eklenir. */
const FILED: Noted[] = ['TASK', 'TICKET', 'PURCHASE', 'PAYMENT', 'CUSTOMER', 'REQUEST', 'ASSET', 'LEAD', 'HELP', 'CANDIDATE'];

/**
 * Kayıt sayfasının sağ sütunu. HER kayıt sayfasında aynıdır ve başka bir şey içermez:
 * üstte Akış | Geçmiş | Notlar | Bildirimler sekmeleri (Akış: yalnızca durum değişiklikleri; Geçmiş: her şey), altında (dosya eklenebilen kayıtlarda) Dosyalar.
 * Kaydın kendi bilgileri, kalemleri ve işlem düğmeleri sol sütunda durur. Yeni kayıt sayfası yazarken:
 * <div className="grid main"><div className="stack">…kaydın kartları…</div><RecordSide entity="…" id={…} /></div>
 */
export function RecordSide({ entity, id }: { entity: Noted; id: number }) {
  const me = useGet<Me>('/auth/me').data;
  if (!me) return <div className="stack" />;
  return <div className="stack record-side"><RecordPanel entity={entity} id={id} me={me} />{FILED.includes(entity) && <Files entity={entity as 'TASK' | 'TICKET' | 'PURCHASE' | 'PAYMENT' | 'CUSTOMER' | 'REQUEST' | 'ASSET' | 'LEAD' | 'HELP' | 'CANDIDATE'} id={id} me={me} />}</div>;
}

function RecordPanel({ entity, id, me }: { entity: Noted; id: number; me: Me }) {
  const history = useGet<{ id: number; at: string; byUser: string; message: string; flow: boolean }[]>(`/activity/${entity}/${id}`);
  const notes = useGet<CommentRow[]>(`/comments/${entity}/${id}`);
  const [tab, setTab] = useState<'akis' | 'gecmis' | 'not' | 'bildirim'>('akis');
  // Bildirimler ve anılabilecek kişiler sekmesi açılınca istenir; her kayıt sayfası açılışında yüklenmez
  const sent = useGet<{ to: string; subject: string; sentAt: string; sentBy: string }[]>(`/activity/${entity}/${id}/sent`, tab === 'bildirim');
  const names = useGet<{ username: string; label: string }[]>('/lookup/mentions', tab === 'not');
  const flow = (history.data ?? []).filter((h) => h.flow);
  const count = (n?: number) => (n ? <i>{n}</i> : null);
  return (
    <section className="card record-panel">
      <div className="viewtabs" role="group" aria-label="Kayıt bilgileri">
        <button type="button" aria-pressed={tab === 'akis'} onClick={() => setTab('akis')}>Akış</button>
        <button type="button" aria-pressed={tab === 'gecmis'} onClick={() => setTab('gecmis')}>Geçmiş{count(history.data?.length)}</button>
        <button type="button" aria-pressed={tab === 'not'} onClick={() => setTab('not')}>Notlar{count(notes.data?.length)}</button>
        <button type="button" aria-pressed={tab === 'bildirim'} onClick={() => setTab('bildirim')}>Bildirimler{count(sent.data?.length)}</button>
      </div>
      {tab === 'akis' && <ol className="timeline flowline">{flow.map((h, n) => <li key={h.id} className={n === 0 ? 'now' : ''}>{h.message}<small>{h.byUser}, {moment(h.at)}</small></li>)}
        {history.data && !flow.length && <li className="muted">Bu kayıtta henüz durum değişikliği yok.</li>}</ol>}
      {tab === 'gecmis' && <ol className="timeline">{(history.data ?? []).map((h) => <li key={h.id}>{h.message}<small>{h.byUser}, {moment(h.at)}</small></li>)}
        {history.data && !history.data.length && <li className="muted">Bu kayıtta henüz bir işlem yok.</li>}</ol>}
      {tab === 'not' && <Comments entity={entity} id={id} me={me} names={names.data} bare />}
      {tab === 'bildirim' && <ol className="timeline">{(sent.data ?? []).map((m, n) => <li key={n}>E-posta: {m.to}<small>{m.subject}</small><small>{m.sentBy}, {moment(m.sentAt)}</small></li>)}
        {sent.data && !sent.data.length && <li className="muted">Bu kayıt için gönderilmiş bildirim yok.{(entity === 'SALE' || entity === 'INVOICE') && ' Belgeyi "Yazdır / PDF" penceresinden e-postayla gönderebilirsiniz.'}</li>}</ol>}
    </section>
  );
}

export function Comments({ entity, id, me, names, bare }: { entity: Noted; id: number; me: Me; names?: { username: string; label: string }[]; bare?: boolean }) {
  const list = useGet<CommentRow[]>(`/comments/${entity}/${id}`);
  const send = useSend();
  const [text, setText] = useState('');
  const box = useRef<HTMLTextAreaElement>(null);
  const typing = /@([\p{L}0-9._-]*)$/u.exec(text);
  const hits = typing && names ? names.filter((n) => `${n.username} ${n.label}`.toLocaleLowerCase('tr').includes(typing[1].toLocaleLowerCase('tr'))).slice(0, 5) : [];
  const content = (
    <>
      {(list.data ?? []).map((c) => (
        <div className="comment" key={c.id}>
          <Avatar name={c.userName} size={34} />
          <div><p><b>{c.userName}</b> <small className="muted">{moment(c.createdAt)}</small></p><p className="pre">{c.body.split(/(@[\p{L}0-9._-]+)/u).map((s, i) => (i % 2 ? <mark key={i}>{s}</mark> : s))}</p></div>
          {(c.userId === me.id || isOffice(me)) && <ConfirmButton className="btn small quiet" label="Sil" confirm="Sil" question="Yorum silinsin mi?" onConfirm={() => send.mutate({ path: `/comments/${c.id}`, method: 'DELETE' })} />}
        </div>
      ))}
      <div className="stack pad">
        <textarea ref={box} rows={3} aria-label="Yorum" placeholder="Yorum yazın. Birine haber vermek için @ ile adını yazın." value={text} onChange={(e) => setText(e.target.value)} />
        {hits.length > 0 && <div className="chips">{hits.map((n) => <button key={n.username} type="button" className="chip" onClick={() => { setText(text.replace(/@[\p{L}0-9._-]*$/u, `@${n.username} `)); box.current?.focus(); }}>{n.label}</button>)}</div>}
        <div className="actions"><button className="btn primary" disabled={!text.trim() || send.isPending} onClick={() => send.mutate({ path: `/comments/${entity}/${id}`, body: { body: text } }, { onSuccess: () => setText('') })}>Gönder</button></div>
      </div>
    </>
  );
  return bare ? content : (
    <Card title="Yorumlar">{content}    </Card>
  );
}
