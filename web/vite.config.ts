import react from "@vitejs/plugin-react";
import { defineConfig } from "vite";

// For development run the Go server on :8088 and `pnpm dev`; everything it serves is proxied.
const server = "http://127.0.0.1:8088";
export default defineConfig({
  plugins: [react()],
  server: { port: 5173, proxy: { "/api": server, "/login": server, "/oauth": server, "/app-login": server, "/mcp": server } },
  build: { emptyOutDir: true },
});
