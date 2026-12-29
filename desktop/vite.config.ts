import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";
import { resolve } from "node:path";
export default defineConfig({
  plugins: [react()],
  clearScreen: false,
  base: "./",
  build: {
    rollupOptions: {input: {main: resolve("index.html"), editor: resolve("editor.html")}},
  },
});
