import { defineConfig } from '@playwright/test';

export default defineConfig({
  testDir: './e2e',
  timeout: 120_000,
  workers: 1,
  use: {
    baseURL: process.env['FINEDATA_URL'] ?? 'http://127.0.0.1:4200',
    channel: 'msedge',
    headless: true,
    viewport: {width: 1440, height: 960},
    trace: 'off',
  },
});
