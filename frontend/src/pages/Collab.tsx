import { useRef, useState } from 'react';
import { api, type FileRow, type CommentRow, type Me, useGet, useSend } from '../api';
import { moment } from '../format';
import { Avatar } from '../inline';
import { toast } from '../toast';
import { Card, ConfirmButton } from '../ui';
import { useQueryClient } from '@tanstack/react-query';

const size = (b: number) => (b > 1_048_576 ? `${(b / 1_048_576).toFixed(1).replace('.', ',')} MB` : `${Math.max(1, Math.round(b / 1024))} KB`);

/** Dosya ve fotoğraf. Telefonda kamera doğrudan açılabilir. */
export function Files({ entity, id, me }: { entity: 'TASK' | 'TICKET' | 'PURCHASE' | 'PERSON'; id: number; me: Me }) {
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
    <Card title="Dosyalar ve fotoğraflar" action={<button className="btn small" disabled={busy} onClick={() => input.current?.click()}>{busy ? 'Yükleniyor…' : 'Ekle'}</button>}>
      <input ref={input} type="file" multiple hidden onChange={(e) => upload(e.target.files)} />
      {!rows.length && <p className="muted">Henüz dosya yok.</p>}
      {images.length > 0 && <div className="photos">{images.map((f) => <a key={f.id} href={`/api/files/${f.id}`} target="_blank" rel="noreferrer"><img src={`/api/files/${f.id}`} alt={f.name} loading="lazy" /></a>)}</div>}
      {rows.map((f) => (
        <div className="row" key={f.id}>
          <span className="row-main"><a className="row-title link-text" href={`/api/files/${f.id}`} target="_blank" rel="noreferrer">{f.name}</a><span className="row-sub">{size(f.size)}, {f.userName}, {moment(f.createdAt)}</span></span>
          {(f.userId === me.id || me.role === 'ADMIN' || me.role === 'OFFICE') && <ConfirmButton className="btn small quiet" label="Sil" confirm="Sil" question={`${f.name} silinsin mi? Geri alınamaz.`} onConfirm={() => send.mutate({ path: `/files/${f.id}`, method: 'DELETE' })} />}
        </div>
      ))}
    </Card>
  );
}

/** Yorumlar. @kullanıcıadı yazılan kişiye bildirim gider. */
/** Not düşülebilen ve geçmişi tutulan kayıtlar. */
export type Noted = 'SALE' | 'INVOICE' | 'CUSTOMER' | 'CONTRACT' | 'PURCHASE' | 'DEVICE';

/**
 * Kaydın yanındaki sekmeli bölüm: Geçmiş (kim ne zaman ne yaptı, program kendiliğinden yazar) ve Notlar (herkesin düşebildiği yorum).
 * İleride aynı yere Bildirimler sekmesi gelecek (e-posta, Mattermost). Yeni kayıt sayfası yazarken sağ sütuna bu bölüm konur.
 */
export function RecordPanel({ entity, id }: { entity: Noted; id: number }) {
  const me = useGet<Me>('/auth/me').data;
  const history = useGet<{ id: number; at: string; byUser: string; message: string }[]>(`/activity/${entity}/${id}`);
  const notes = useGet<CommentRow[]>(`/comments/${entity}/${id}`);
  // E-postayla gönderilebilen belgelerde üçüncü sekme: kime ne zaman gönderildi
  const mailed = entity === 'SALE' || entity === 'INVOICE';
  const sent = useGet<{ to: string; subject: string; sentAt: string; sentBy: string }[]>(`/mail/sent/${entity}/${id}`, mailed);
  const [tab, setTab] = useState<'gecmis' | 'not' | 'bildirim'>('gecmis');
  if (!me) return null;
  return (
    <section className="card record-panel">
      <div className="viewtabs" role="group" aria-label="Kayıt bilgileri">
        <button type="button" aria-pressed={tab === 'gecmis'} onClick={() => setTab('gecmis')}>Geçmiş{history.data && <i>{history.data.length}</i>}</button>
        <button type="button" aria-pressed={tab === 'not'} onClick={() => setTab('not')}>Notlar{notes.data && notes.data.length > 0 && <i>{notes.data.length}</i>}</button>
        {mailed && <button type="button" aria-pressed={tab === 'bildirim'} onClick={() => setTab('bildirim')}>Bildirimler{sent.data && sent.data.length > 0 && <i>{sent.data.length}</i>}</button>}
      </div>
      {tab === 'gecmis' && <ol className="timeline">{(history.data ?? []).map((h) => <li key={h.id}>{h.message}<small>{h.byUser}, {moment(h.at)}</small></li>)}
        {history.data && !history.data.length && <li className="muted">Bu kayıtta henüz bir işlem yok.</li>}</ol>}
      {tab === 'not' && <Comments entity={entity} id={id} me={me} bare />}
      {tab === 'bildirim' && <ol className="timeline">{(sent.data ?? []).map((m, n) => <li key={n}>E-posta: {m.to}<small>{m.subject}</small><small>{m.sentBy}, {moment(m.sentAt)}</small></li>)}
        {sent.data && !sent.data.length && <li className="muted">Bu belge henüz kimseye gönderilmedi. "Yazdır / PDF" penceresinden e-postayla gönderebilirsiniz.</li>}</ol>}
    </section>
  );
}

export function Comments({ entity, id, me, names, bare }: { entity: 'TASK' | 'TICKET' | Noted; id: number; me: Me; names?: { username: string; label: string }[]; bare?: boolean }) {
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
          {(c.userId === me.id || me.role === 'ADMIN' || me.role === 'OFFICE') && <ConfirmButton className="btn small quiet" label="Sil" confirm="Sil" question="Yorum silinsin mi?" onConfirm={() => send.mutate({ path: `/comments/${c.id}`, method: 'DELETE' })} />}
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
