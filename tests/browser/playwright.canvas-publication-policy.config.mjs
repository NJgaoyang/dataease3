import { defineConfig } from '@playwright/test'
export default defineConfig({
  testDir:'./specs', testMatch:'canvas-publication-policy.spec.mjs',
  workers:1, retries:0, timeout:15000, reporter:'list',
  outputDir:'/tmp/de-canvas-publication-browser-artifacts',
  use:{headless:true, viewport:{width:1440,height:900}, trace:'off', screenshot:'off'}
})
