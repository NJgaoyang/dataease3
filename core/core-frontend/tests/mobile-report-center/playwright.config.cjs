module.exports = {
  testDir: __dirname,
  testMatch: 'browser.cjs',
  timeout: 30000,
  workers: 1,
  reporter: 'dot',
  outputDir: '/tmp/dataease-mobile-report-results',
  use: { channel: process.env.PLAYWRIGHT_CHANNEL || 'chrome', trace: 'retain-on-failure' }
}
