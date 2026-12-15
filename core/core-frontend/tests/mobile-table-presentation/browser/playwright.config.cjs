module.exports = {
  testDir: __dirname,
  testMatch: 'metric-size.cjs',
  outputDir: '/tmp/dataease-mobile-metric-size-results',
  reporter: 'line',
  use: {
    channel: process.env.PLAYWRIGHT_CHANNEL || 'chrome',
    launchOptions: { executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE_PATH },
    viewport: { width: 390, height: 720 }
  }
}
