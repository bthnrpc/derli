import '@fontsource-variable/bricolage-grotesque';
import '@fontsource-variable/public-sans';
import { MutationCache, QueryCache, QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { BrowserRouter } from 'react-router-dom';
import { App } from './App';
import { ApiError } from './api';
import './styles.css';
import { applyTheme } from './theme';
import { Toaster } from './ui';

// Oturum düştüyse kullanıcı bilgisi tazelenir, App giriş ekranına döner
const onError = (e: Error, path?: unknown) => {
  if (e instanceof ApiError && e.status === 401 && path !== '/auth/me') client.invalidateQueries({ queryKey: ['/auth/me'] });
};

const client: QueryClient = new QueryClient({
  defaultOptions: { queries: { staleTime: 10_000, retry: (n, e) => n < 2 && !(e instanceof ApiError) } },
  // Her başarılı işlemden sonra ekrandaki veriler tazelenir
  mutationCache: new MutationCache({ onSuccess: () => client.invalidateQueries(), onError: (e) => onError(e) }),
  queryCache: new QueryCache({ onError: (e, q) => onError(e, q.queryKey[0]) }),
});

applyTheme();
// Bağlantı yokken programın açılabilmesi için (public/sw.js); geliştirme sunucusunda kurulmaz
if (import.meta.env.PROD && 'serviceWorker' in navigator) window.addEventListener('load', () => { navigator.serviceWorker.register('/sw.js').catch(() => undefined); });
createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <QueryClientProvider client={client}>
      <BrowserRouter>
        <App />
        <Toaster />
      </BrowserRouter>
    </QueryClientProvider>
  </StrictMode>,
);
