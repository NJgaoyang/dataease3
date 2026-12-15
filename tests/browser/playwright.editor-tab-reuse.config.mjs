import {defineConfig} from '@playwright/test'
export default defineConfig({
 testDir:'./specs',testMatch:'editor-tab-reuse.spec.mjs',workers:1,retries:0,timeout:15000,
 reporter:'list',outputDir:'/tmp/de-editor-tab-reuse',use:{headless:true,viewport:{width:1440,height:900}}
})
