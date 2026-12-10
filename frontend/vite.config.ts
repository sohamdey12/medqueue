import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

export default defineConfig({
  plugins: [react()],
  server: {
    host: '127.0.0.1',
    proxy: {
      '/status': {
        target: 'http://127.0.0.1:8081',
        rewrite: () => '/actuator/health/readiness',
      },
      '/api': 'http://127.0.0.1:8080',
    },
  },
})
