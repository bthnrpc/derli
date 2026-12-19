import { type Org, useGet, useSend } from '../api';
import { Card, FormPage, Loaded, Page, Row, useSub } from '../ui';

/** Şirketler ve şubeleri. Tek şubeli firmada başka hiçbir yerde görünmez; ikinci şube eklenince hesap menüsünde şube seçimi çıkar. */
export function OrgSettings() {
  const q = useGet<Org>('/org');
  const [sub, open] = useSub();
  const send = useSend('Kaydedildi');
  const done = { onSuccess: () => open(null) };
  const companies = q.data?.companies ?? [];
  if (sub && q.data) {
    const [kind, id] = sub.split('-');
    if (kind === 'sirket') {
      const c = companies.find((x) => String(x.id) === id);
      return <FormPage title={c ? c.name : 'Yeni şirket'} sub={c ? undefined : 'Ayrı vergi numarası olan her firma ayrı şirkettir. İlk şubesi "Merkez" adıyla birlikte açılır.'} busy={send.isPending} onClose={() => open(null)} initial={c ?? { active: true }}
        fields={[{ name: 'name', label: 'Şirket adı', required: true }, { name: 'taxNo', label: 'Vergi numarası', half: true }, { name: 'taxOffice', label: 'Vergi dairesi', half: true }, { name: 'address', label: 'Adres', type: 'area' },
          { name: 'active', label: 'Açık', type: 'check', hint: 'Kapatılan şirketin şubeleri seçilemez, eski kayıtları durur.' }]}
        onSubmit={(v) => send.mutate({ path: c ? `/org/companies/${c.id}` : '/org/companies', method: c ? 'PUT' : 'POST', body: v }, done)} />;
    }
    const b = kind === 'sube' ? companies.flatMap((c) => c.branches).find((x) => String(x.id) === id) : undefined;
    return <FormPage title={b ? b.name : 'Yeni şube'} busy={send.isPending} onClose={() => open(null)} initial={b ?? { companyId: kind === 'yeni' ? id : companies[0]?.id, active: true }}
      fields={[{ name: 'name', label: 'Şube adı', required: true, hint: 'Örnek: Kadıköy, Ankara, Depo' }, ...(companies.length > 1 ? [{ name: 'companyId', label: 'Şirket', type: 'select' as const, options: companies.map((c) => ({ value: String(c.id), label: c.name })) }] : []),
        { name: 'active', label: 'Açık', type: 'check', hint: 'Kapatılan şube seçilemez, eski kayıtları durur.' }]}
      onSubmit={(v) => send.mutate({ path: b ? `/org/branches/${b.id}` : '/org/branches', method: b ? 'PUT' : 'POST', body: { ...v, companyId: Number(v.companyId ?? b?.companyId ?? companies[0].id) } }, done)} />;
  }
  return (
    <Page title="Şirket ve şubeler" sub="Müşteri ve ürün kartları ortaktır. Servis kaydı, fatura, alış, çek ve kasa şubeye bağlıdır." back="/ayarlar" narrow action={<button className="btn small" onClick={() => open('sirket-yeni')}>Yeni şirket</button>}>
      <Loaded q={q}>{(d) => <>{d.companies.map((c) => (
        <Card key={c.id} title={<>{c.name}{!c.active && <small className="muted"> · kapalı</small>}</>} sub={[c.taxNo && `VKN ${c.taxNo}`, c.taxOffice].filter(Boolean).join(', ') || undefined}
          action={<><button className="btn small quiet" onClick={() => open(`sirket-${c.id}`)}>Düzenle</button><button className="btn small" onClick={() => open(`yeni-${c.id}`)}>Şube ekle</button></>}>
          {c.branches.map((b) => <Row key={b.id} onClick={() => open(`sube-${b.id}`)} faded={!b.active} title={b.name} sub={b.active ? undefined : 'Kapalı'} right="›" />)}
        </Card>
      ))}</>}</Loaded>
    </Page>
  );
}
