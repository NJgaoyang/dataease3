import { defineConfig } from '@playwright/test'
export default defineConfig({
  testDir:'./specs',testMatch:'metric-alert.spec.mjs',workers:1,retries:0,reporter:'dot',
  outputDir:'./output/metric-alert-results',
  use:{baseURL:'http://127.0.0.1:4296',screenshot:'only-on-failure'},
  webServer:{command:'node fixtures/metric-alert/server.mjs',url:'http://127.0.0.1:4296',timeout:30000}
})
