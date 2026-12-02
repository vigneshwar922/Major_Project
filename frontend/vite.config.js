import { defineConfig, loadEnv } from 'vite';

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), 'DEVIBE_');
  const proxy = { '/api': { target: env.DEVIBE_API_TARGET || 'http://127.0.0.1:8080' } };
  return { server: { proxy }, preview: { proxy } };
});
