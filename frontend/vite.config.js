import { defineConfig } from 'vite';
import vue from '@vitejs/plugin-vue';
import { stat } from 'node:fs/promises';
import { resolve } from 'node:path';

// Vite 6's static server treats bytes=-N as bytes=0-N. Normalize only local MV suffix requests.
function mvSuffixRanges() {
  const install = root => (req, res, next) => {
    const path = (req.url || '').split('?')[0];
    const suffix = /^bytes=-(\d+)$/.exec(req.headers.range || '');
    if (!/^\/media\/mv\/[\w-]+\.mp4$/.test(path) || !suffix) return next();
    stat(resolve(root, '.' + path)).then(file => {
      const count = Number(suffix[1]);
      if (!Number.isFinite(count) || count <= 0 || file.size === 0) {
        res.writeHead(416, { 'Content-Range': `bytes */${file.size}` });
        return res.end();
      }
      req.headers.range = `bytes=${Math.max(0, file.size - count)}-${file.size - 1}`;
      next();
    }, () => next());
  };
  return {
    name: 'mv-suffix-ranges',
    configureServer(server) { server.middlewares.use(install(server.config.publicDir)); },
    configurePreviewServer(server) { server.middlewares.use(install(resolve(server.config.root, server.config.build.outDir))); },
  };
}

export default defineConfig({plugins:[vue(),mvSuffixRanges()],server:{port:Number(process.env.FRONTEND_PORT||5174),strictPort:true,proxy:{'/api':{target:process.env.API_TARGET || 'http://127.0.0.1:48080',changeOrigin:true,rewrite:p=>p.replace(/^\/api/,'')}}}});
