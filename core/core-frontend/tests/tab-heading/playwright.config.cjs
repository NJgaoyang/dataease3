module.exports = {
  testDir: __dirname,
  testMatch: ['browser.cjs', 'resize.cjs'],
  outputDir: '/tmp/dataease-tab-heading-results',
  reporter: 'line',
  use: {
    channel: process.env.PLAYWRIGHT_CHANNEL || 'chrome',
    launchOptions: { executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE_PATH }
  }
}
