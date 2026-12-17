import type { Values } from '../../ui';
import { type Params, pct, ratio } from './types';

export const PARAMS: [keyof Params, string, string, boolean][] = [
  ['decay', 'Aynı işe eklenen her kişi, bir öncekinin yüzde kaçı kadar katkı verir?', '100: katkı hiç azalmaz. 70: ikinci kişi 0,7, üçüncü 0,49 kişilik iş çıkarır.', false],
  ['risk', 'Genelde yüzde kaç uzar?', 'Öngörülemeyen gecikme payı.', false],
  ['overlap', 'Geçiş: yüzde kaçı önceki aşama sürerken yapılabilir?', '0 yazarsanız önceki aşamanın bitmesi beklenir.', true],
  ['drag', 'Yan yana yürüyen aşamayı beklerken yüzde kaç kaybeder?', 'Örneğin ekranın, servisin hazır olmasını beklemesi.', true],
];
export const paramsFor = (after: string[]) => PARAMS.filter(([, , , chained]) => !chained || after.length > 0);
export const toForm = (p: Params | undefined, prefix = '') => Object.fromEntries(PARAMS.map(([k]) => [prefix + k, pct(p?.[k])]));
export const fromForm = (v: Values, prefix = '') => Object.fromEntries(PARAMS.map(([k]) => [k, ratio(v[prefix + k] ?? null)])) as unknown as Params;
