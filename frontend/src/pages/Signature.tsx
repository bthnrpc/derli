import { useEffect, useRef, useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { useQueryClient } from '@tanstack/react-query';
import { api } from '../api';
import { toast } from '../toast';
import { Page } from '../ui';

/** Dosya adı bu önekle başlayan ek, servis fişinde müşteri imzası olarak gösterilir. */
export const SIGNATURE = 'Müşteri imzası';

/** Müşteri imzasını telefonda parmakla alır ve servis kaydına resim olarak ekler. */
export function Signature() {
  const { id } = useParams();
  const navigate = useNavigate();
  const client = useQueryClient();
  const canvas = useRef<HTMLCanvasElement>(null);
  const drawing = useRef(false);
  const [name, setName] = useState('');
  const [drawn, setDrawn] = useState(false);
  const [busy, setBusy] = useState(false);

  // Kâğıda basılacağı için zemin beyaz, çizgi koyu; ekran yoğunluğuna göre keskin çizilir
  const reset = () => {
    const c = canvas.current!;
    const ratio = Math.max(1, window.devicePixelRatio || 1);
    c.width = c.clientWidth * ratio;
    c.height = c.clientHeight * ratio;
    const g = c.getContext('2d')!;
    g.scale(ratio, ratio);
    g.fillStyle = '#fff';
    g.fillRect(0, 0, c.clientWidth, c.clientHeight);
    g.strokeStyle = '#14213d';
    g.lineWidth = 2.4;
    g.lineCap = 'round';
    g.lineJoin = 'round';
    setDrawn(false);
  };
  useEffect(reset, []);

  const at = (e: React.PointerEvent) => { const r = canvas.current!.getBoundingClientRect(); return [e.clientX - r.left, e.clientY - r.top] as const; };
  const down = (e: React.PointerEvent) => { e.preventDefault(); canvas.current!.setPointerCapture(e.pointerId); drawing.current = true; const g = canvas.current!.getContext('2d')!; const [x, y] = at(e); g.beginPath(); g.moveTo(x, y); };
  const move = (e: React.PointerEvent) => { if (!drawing.current) return; const g = canvas.current!.getContext('2d')!; const [x, y] = at(e); g.lineTo(x, y); g.stroke(); setDrawn(true); };
  const up = () => { drawing.current = false; };

  const save = () => {
    setBusy(true);
    canvas.current!.toBlob(async (blob) => {
      try {
        const form = new FormData();
        const who = name.trim().replace(/[\\/:*?"<>|]/g, ' ');
        form.append('file', blob!, `${SIGNATURE} - ${who} - ${new Date().toLocaleString('tr-TR').replace(/[/:]/g, '.')}.png`);
        await api(`/files/TICKET/${id}`, 'POST', form);
        await client.invalidateQueries();
        toast('İmza kaydedildi');
        navigate(`/servis/${id}/fis`, { replace: true });
      } catch (e) {
        toast((e as Error).message, true);
        setBusy(false);
      }
    }, 'image/png');
  };

  return (
    <Page title="Müşteri imzası" sub="Müşteri parmağıyla ya da kalemle aşağıdaki kutuya imza atar. İmza servis kaydına eklenir ve fişte görünür." back={`/servis/${id}/fis`} narrow>
      <div className="card form">
        <div className="field cell"><label htmlFor="imza-ad">İmzalayanın adı soyadı</label><input id="imza-ad" value={name} maxLength={80} onChange={(e) => setName(e.target.value)} autoComplete="off" /></div>
        <div className="cell"><canvas ref={canvas} className="sign-pad" aria-label="İmza alanı" onPointerDown={down} onPointerMove={move} onPointerUp={up} onPointerCancel={up} /></div>
        <div className="cell actions"><button type="button" className="btn" onClick={reset}>Temizle</button></div>
      </div>
      <div className="dock"><button className="btn primary" disabled={!drawn || !name.trim() || busy} onClick={save}>{busy ? 'Kaydediliyor…' : 'İmzayı kaydet'}</button></div>
    </Page>
  );
}
