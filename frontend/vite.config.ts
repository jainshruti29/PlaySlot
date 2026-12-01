import process from 'node:process';
import react from '@vitejs/plugin-react';
import { defineConfig, loadEnv } from 'vite';
import { resolveApiUrls } from './src/api/config.ts';

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), ['VITE_', 'BACKEND_PROXY_TARGET']);
  const { apiBaseUrl, healthUrl } = resolveApiUrls(env);
  const backend = env.BACKEND_PROXY_TARGET || 'http://127.0.0.1:8082';
  const proxy = Object.fromEntries(
    [apiBaseUrl, healthUrl]
      .filter((url) => url.startsWith('/'))
      .map((path) => [path, { target: backend, changeOrigin: true }]),
  );

  return {
    plugins: [react()],
    server: {
      host: '127.0.0.1',
      port: 5173,
      strictPort: true,
      proxy,
    },
  };
});
