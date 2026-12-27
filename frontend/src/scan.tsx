import { useEffect, useRef, useState } from 'react';
import { createPortal } from 'react-dom';

/** Tarayıcı kamerayla barkod okuyabiliyor mu (telefonların çoğunda evet; okuyamayan tarayıcıda düğme hiç çıkmaz, el terminali ve klavye yine çalışır). */
export const canScan = () => typeof window !== 'undefined' && 'BarcodeDetector' in window && !!navigator.mediaDevices?.getUserMedia;

/** Kamerayla barkod okuma düğmesi: okunan kod onCode ile verilir. keep: pencere açık kalır, art arda okutulur (sayım). */
export function ScanButton({ onCode, keep, className = 'btn small', label = 'Barkod okut' }: { onCode: (code: string) => void; keep?: boolean; className?: string; label?: string }) {
  const [open, setOpen] = useState(false);
  if (!canScan()) return null;
  return <><button type="button" data-view className={className} onClick={() => setOpen(true)}>{label}</button>{open && <Scanner keep={keep} onCode={(c) => { onCode(c); if (!keep) setOpen(false); }} onClose={() => setOpen(false)} />}</>;
}

function Scanner({ onCode, onClose, keep }: { onCode: (code: string) => void; onClose: () => void; keep?: boolean }) {
  const video = useRef<HTMLVideoElement>(null);
  const [error, setError] = useState('');
  const [last, setLast] = useState('');
  const report = useRef(onCode);
  report.current = onCode;
  useEffect(() => {
    let stream: MediaStream | null = null;
    let timer = 0;
    let stopped = false;
    let seen = '';
    let seenAt = 0;
    // eslint-disable-next-line @typescript-eslint/no-explicit-any
    const detector = new (window as any).BarcodeDetector({ formats: ['ean_13', 'ean_8', 'code_128', 'code_39', 'upc_a', 'upc_e', 'qr_code', 'itf'] });
    navigator.mediaDevices.getUserMedia({ video: { facingMode: 'environment' } }).then((s) => {
      if (stopped) { s.getTracks().forEach((t) => t.stop()); return; }
      stream = s;
      if (video.current) { video.current.srcObject = s; void video.current.play(); }
      timer = window.setInterval(async () => {
        if (!video.current || video.current.readyState < 2) return;
        try {
          const found = await detector.detect(video.current);
          const code = found[0]?.rawValue as string | undefined;
          // Aynı barkod kameranın önünde dururken art arda sayılmasın: iki saniye içinde yinelenen okuma atlanır
          if (code && (code !== seen || Date.now() - seenAt > 2000)) { seen = code; seenAt = Date.now(); setLast(code); report.current(code); }
        } catch { /* kare okunamadı, sonraki denenir */ }
      }, 250);
    }).catch(() => setError('Kamera açılamadı. Tarayıcıya kamera izni verin ya da kodu elle yazın.'));
    return () => { stopped = true; window.clearInterval(timer); stream?.getTracks().forEach((t) => t.stop()); };
  }, []);
  return createPortal(
    <div className="scan-veil" role="dialog" aria-label="Barkod okut">
      <div className="scan-box">
        {error ? <p className="form-error">{error}</p> : <video ref={video} playsInline muted />}
        <p className="muted">{keep ? (last ? `Okundu: ${last}. Sıradakini gösterin.` : 'Barkodu kameraya gösterin; art arda okutabilirsiniz.') : 'Barkodu kameraya gösterin.'}</p>
        <button type="button" className="btn" onClick={onClose}>{keep ? 'Bitti' : 'Vazgeç'}</button>
      </div>
    </div>, document.body);
}

// Code 128 çubuk genişlikleri (0-102 veri, 103-105 başlangıç, 106 bitiş). Her desen 11 birimdir, bitiş 13.
const C128 = ('212222 222122 222221 121223 121322 131222 122213 122312 132212 221213 221312 231212 112232 122132 122231 113222 123122 123221 223211 221132 221231 213212 223112 312131 311222 321122 321221 312212 322112 322211 '
  + '212123 212321 232121 111323 131123 131321 112313 132113 132311 211313 231113 231311 112133 112331 132131 113123 113321 133121 313121 211331 231131 213113 213311 213131 311123 311321 331121 312113 312311 332111 '
  + '314111 221411 431111 111224 111422 121124 121421 141122 141221 112214 112412 122114 122411 142112 142211 241211 221114 413111 241112 134111 111242 121142 121241 114212 124112 124211 411212 421112 421211 212141 '
  + '214121 412121 111143 111341 131141 114113 114311 411113 411311 113141 114131 311141 411131 211412 211214 211232 2331112').split(' ');

/** Metni Code 128 (B takımı) çubuklarına çevirir; yazılamayan harf varsa boş döner. */
export function code128(text: string): number[] | null {
  const values: number[] = [];
  for (const ch of text) {
    const v = ch.charCodeAt(0) - 32;
    if (v < 0 || v > 94) return null;
    values.push(v);
  }
  if (!values.length) return null;
  const check = (104 + values.reduce((s, v, i) => s + v * (i + 1), 0)) % 103;
  return [104, ...values, check, 106].flatMap((v) => C128[v].split('').map(Number));
}

/** Barkod çizimi: çubuklar SVG olduğu için her boyutta ve yazıcıda keskindir. */
export function Barcode({ value, height = 44 }: { value: string; height?: number }) {
  const bars = code128(value);
  if (!bars) return <span className="muted">{value}</span>;
  const total = bars.reduce((s, w) => s + w, 0) + 20;
  let x = 10;
  return (
    <svg viewBox={`0 0 ${total} ${height}`} preserveAspectRatio="none" width="100%" height={height} role="img" aria-label={`Barkod ${value}`}>
      <rect width={total} height={height} fill="#fff" />
      {bars.map((w, i) => { const r = i % 2 === 0 ? <rect key={i} x={x} y={0} width={w} height={height} fill="#000" /> : null; x += w; return r; })}
    </svg>
  );
}
