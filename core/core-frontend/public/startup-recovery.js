/* Early startup guard, deliberately independent of the application bundle. */
;(function () {
  var root = document.getElementById('de-startup-status')
  var app = document.getElementById('app')
  if (!root || !app) return
  try {
    var pendingReload = sessionStorage.getItem('de-pending-auto-reload')
    sessionStorage.removeItem('de-pending-auto-reload')
    var reloadRecord = JSON.parse(pendingReload || 'null')
    var knownReloadReasons = ['policy-generation', 'report-publication', 'publication-recovery',
      'share-authorization', 'session-refresh-rejected', 'locale-change', 'report-timer',
      'preview-route-change', 'preview-history-change']
    if (reloadRecord && knownReloadReasons.indexOf(reloadRecord.reason) >= 0 &&
        typeof reloadRecord.at === 'number' && Date.now() - reloadRecord.at >= 0 &&
        Date.now() - reloadRecord.at < 120000) {
      sessionStorage.setItem('de-last-auto-reload', JSON.stringify({ reason: reloadRecord.reason, at: reloadRecord.at }))
      console.warn('[DataEase automatic reload]', reloadRecord.reason)
    }
  } catch {
    // Diagnostics are optional.
  }
  var title = document.getElementById('de-startup-title')
  var detail = document.getElementById('de-startup-detail')
  var actions = document.getElementById('de-startup-actions')
  var ready = false
  var failed = false
  var networkRetried = false
  var timer
  var reasons = {
    timeout: '系统初始化时间较长，请检查网络连接后重试。',
    network: '网络暂时不可用，请检查连接后重试。',
    resource: '页面资源加载失败，可能正在更新版本，请重新加载。',
    permission: '暂时无法完成权限验证。为保护数据，系统未打开报表，请重试。',
    navigation: '页面初始化失败，请重新加载。',
    startup: '系统启动失败，请重新加载。'
  }
  var fail = function (reason, force) {
    if (ready && !force) return
    failed = true
    clearTimeout(timer)
    reason = Object.prototype.hasOwnProperty.call(reasons, reason) ? reason : 'startup'
    root.dataset.state = 'error'
    root.hidden = false
    app.classList.add('de-startup-hidden')
    title.textContent = '暂时无法打开页面'
    detail.textContent = reasons[reason]
    actions.hidden = false
    // Never print a URL, exception body, credential or request payload.
    console.warn('[DataEase startup]', reason)
  }
  var retry = function () {
    // An explicit reload is allowed, but never silently discard an editor draft.
    if (ready && /^#\/(?:dashboard|dvCanvas|chart)(?:[/?]|$)/.test(location.hash) &&
        !window.confirm('重新加载可能丢失未保存的编辑内容，是否继续？')) return
    location.reload()
  }
  document.getElementById('de-startup-retry').addEventListener('click', retry)
  window.__deStartupRecovery = {
    fail: fail,
    ready: function () {
      ready = true
      failed = false
      clearTimeout(timer)
      app.classList.remove('de-startup-hidden')
      root.hidden = true
    },
    isReady: function () { return ready && !failed }
  }
  // Keep the initial loading page present even if the entry module never executes.
  timer = setTimeout(function () { fail('timeout') }, 30000)
  window.addEventListener('error', function (event) {
    var target = event.target
    if (target && (target.tagName === 'SCRIPT' || target.tagName === 'LINK' &&
        /^(stylesheet|modulepreload)$/.test(target.rel))) fail('resource')
    else if (event instanceof ErrorEvent) fail('startup')
  }, true)
  window.addEventListener('unhandledrejection', function () { fail('startup') })
  window.addEventListener('vite:preloadError', function () { fail('resource') })
  window.addEventListener('offline', function () { fail('network') })
  // Do not reload automatically: an SSO ticket may be single-use, and an editor
  // can contain unsaved work. A cold route may retry through its own guard.
  window.addEventListener('online', function () {
    if (!ready && failed && !networkRetried) {
      networkRetried = true
      detail.textContent = '网络已恢复，可点击重新加载继续。'
    }
  })
  if (navigator.onLine === false) fail('network')
})()
