module.exports = {
  testDir: __dirname,
  testMatch: 'browser.cjs',
  outputDir: '/tmp/dataease-table-summary-results',
  reporter: 'line',
  use: {
    channel: process.env.PLAYWRIGHT_CHANNEL || 'chrome',
    launchOptions: { executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE_PATH }
  }
}
