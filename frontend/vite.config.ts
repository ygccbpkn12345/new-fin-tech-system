import { defineConfig } from "vite";
import vue from "@vitejs/plugin-vue";
export default defineConfig({
  plugins: [vue()],
  server: {
    host: "127.0.0.1",
    port: 5176,
    strictPort: true,
    proxy: {
      "/api": {
        target: process.env.JAVA_API_URL || "http://127.0.0.1:8080",
        changeOrigin: true,
      },
    },
  },
  build: { chunkSizeWarningLimit: 1700 },
});
