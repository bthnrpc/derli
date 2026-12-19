export type Theme = 'light' | 'dark' | 'system';
const KEY = 'derli-tema';
const dark = window.matchMedia('(prefers-color-scheme: dark)');

/** Varsayılan açık temadır; koyu görünüm yalnızca kullanıcı seçerse gelir. */
export const getTheme = (): Theme => {
  try {
    const t = localStorage.getItem(KEY);
    return t === 'dark' || t === 'system' ? t : 'light';
  } catch {
    return 'light';
  }
};
export const applyTheme = (t: Theme = getTheme()) => {
  document.documentElement.dataset.theme = t === 'dark' || (t === 'system' && dark.matches) ? 'dark' : 'light';
};
export const setTheme = (t: Theme) => {
  try {
    localStorage.setItem(KEY, t);
  } catch {
    /* gizli pencerede saklanamaz, bu oturumda geçerli olur */
  }
  applyTheme(t);
};
dark.addEventListener('change', () => applyTheme());
