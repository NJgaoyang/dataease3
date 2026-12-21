# 移动端小程序仪表板宫格

## 页面规范
移动端 `/mobile.html#/index` 显示蓝色渐变 48px 品牌栏，名称读取系统外观配置。未配置或仍为默认 DataEase 时，移动端显示“宜租乐BI”，PC 端名称不变。白色圆角响应式宫格卡片，12px 外边距、8px 间距，32px 图标背景、18px 柱状图图标，13px 两行名称。

普通手机浏览器和微信小程序共用 `/mobile.html#/index` 首页。品牌栏下按服务端顺序直接列出已开启移动端且当前账号有权查看的已发布报表，卡片只显示图标和名称。首页不显示搜索、分类、收藏、最近访问或修改时间，也不读写历史收藏和最近访问记录。列表样式不依赖 `miniProgram=1`，现有小程序免登录链接仍可使用。两种入口都保留报表内部的筛选器。

首页通过 `GET /de2api/community/mobile/dashboards/catalog` 获取列表和版本号。后台刷新时携带上次的版本号，版本未变时保留当前列表。服务端筛选正式表、已发布（状态 1、2）、非删除、非目录、非私有复制占位，且与资源目录中的组织及叶节点一致，按创建时间和 ID 倒序。批量复用 RBAC 查看权限和权限版本重验。系统管理员全局、组织管理员本组织、业务角色按授权。接口不在匿名白名单，不允许分享或代理身份。

列表和移动预览接口 `GET /de2api/community/mobile/dashboards/{id}` 均要求正式表的 `mobile_layout = true`，管理员和宽屏设备同样适用。开关关闭或为空时，报表不出现在列表中，也无法通过旧的移动预览链接打开。修改“开启移动端”后需重新发布才生效，仅保存草稿不影响已发布版本。现有图表查询及行列权限保持不变。

普通浏览器（包括使用 /index?miniProgram=1 免登录的 PC/手机浏览器）点击卡片使用现有 /panel/mobile?dvId=ID 路由，浏览器原生后退返回列表。miniProgram=1 仅标记小程序展示及会话模式，不证明微信原生导航能力；只有实际微信环境提示或已存在且 getEnv 确认的小程序桥接才使用原生导航。普通浏览器无桥接时不加载微信 SDK。列表恢复滚动位置，前台定期及恢复可见时重验授权；会话变化清除旧列表及预览内容。小程序会话过期显示重新进入提示，不提供密码登录入口。普通移动浏览器保留账号密码登录。完整签名协议的默认 SSO redirectUrl /workbranch/index：普通浏览器按 768px 宽度决定入口，小程序始终进入 /index。三参数免登录 URL 固定 /index?miniProgram=1，普通浏览器也可直接打开报表。

## 手机和平板自适应

| WebView / 浏览器 CSS 宽度 | 每行卡片 |
| --- | --- |
| 小于 600px | 3 |
| 600–767px | 4 |
| 768–1023px | 5 |
| 1024px 及以上 | 6 |

保留原样式及品牌栏，宫格最大宽度 1200px 并居中，旋转时 CSS 自动重排。普通浏览器进入首页或登录入口时，根据 CSS viewport 宽度选择：小于 768px 进入移动报表宫格，大于等于 768px 进入原 PC 工作台。微信小程序无论宽度始终进入报表宫格。显式访问 mobile.html 仍可用于各宽度的只读报表测试。原 PC 编辑、分享、嵌入深链接不因本次宽度规则强制切换，避免未保存编辑被中断。

同一 /panel/mobile?dvId=ID 预览路由先校验发布状态、移动端开关和查看权限。小于 768px 使用移动画布，大于等于 768px 使用已发布 PC 画布。设备 UA、横竖屏名称不参与画布选择。监听 resize，只有跨越 768px 断点时重新验证权限、取消旧请求并重新加载对应画布。同一断点内由原画布尺寸监听器自动调整，不重复加载画布。跨断点重新加载可能重置当前筛选/钻取状态。无额外返回、编辑、管理入口，小程序原生导航及签名协议不变。

## PC 编辑器切换移动布局

移动布局设计器通过 iframe 加载 mobile.html#/panel。各窗口的资源树初始化可能暂时清空共享 panel-weight/screen-weight 缓存，这不是权限撤销。PC 仪表板和大屏编辑器统一使用服务端 checkCanvasChange 的 MANAGE 校验；共享缓存变化仅触发合并后的重新验证，另每 15 秒轻量复核一次。版本比较返回 Success 或 Repeat 均表示当前用户通过了服务端权限检查。真实拒绝或会话身份变化时作废编辑会话及未完成查询；临时网络失败不触发误关编辑器，保存、发布仍由后端独立校验。离开编辑器时销毁监听器及定时器。不对 admin 或其他角色增加前端权限豁免。

## 小程序原生返回（需要宿主小程序页面接线）

DataEase 已实现 wx.miniProgram.navigateTo 适配，优先使用宿主已有微信 SDK，缺失时按需加载官方 HTTPS JS-SDK。原生预览页默认路径 /pages/bi/preview；宿主可以在列表免登录请求的**签名 redirectUrl** 中指定已注册页面，例如：

```
/index?miniProgram=1&miniProgramPreviewPath=%2Fpages%2Fbi%2Fpreview
```

小程序业务后端完成手机号身份核验和 HMAC 签名，继续请求现有 POST /de2api/tpa/wechat-mini-app/url。报表列表可使用 mobile、timestamp、sign 三参数协议；原生预览页或自定义路径必须使用完整签名协议（签名的最后一行必须是完整 redirectUrl）。返回一次性 URL。不要向小程序发送 JWT、密钥，不要把签名接口作为匿名按手机号换 token 服务。

建议小程序注册两个页面（可复用已有业务页面，只需匹配路径）：
- /pages/bi/index：调用业务后端取得列表免登录 URL，以 web-view src 打开。
- /pages/bi/preview：接收字符串 dvId。调用业务后端取得新的一次性 URL，签名 redirectUrl 为 /panel/mobile?dvId=实际ID&miniProgram=1。后端从自身已认证用户会话取得手机号，不信任小程序传入账号。服务器再次校验仪表板权限。

页面栈：业务首页 → BI 列表 → BI 预览；微信左上角返回依次回到 BI 列表、业务首页。无需网页返回按钮。不依赖两个 WebView 共享 token。已确认或检测到真实微信小程序环境时，原生导航失败给出微信环境或预览页配置错误提示，不静默回退到无法保证原生返回的模式。普通浏览器可使用相同签名 redirectUrl 调试 BI 内部预览；这不代表宿主原生返回已通过验收。小程序尚未注册原生预览页时必须完成以下接线，不能仅靠 DataEase 代码创建宿主页面。

示例 WXML（两个原生页面均可复用）：

```xml
<web-view wx:if="{{url}}" src="{{url}}" />
```

三参数和完整签名的 `/url` 请求都返回 `success`、`data`、`message`。成功时 `data` 是可直接打开的一次性地址，失败时为 `null`。业务后端应保留 HTTP 状态和这三个字段。接入方需将原先读取 `data.url` 的代码改为读取 `data`，详见[免登录接口说明](external-api-login.md)。

下面的示例中，`requestBiUrl` 调用宿主已认证的业务后端，返回解析后的 JSON 响应体。

```js
Page({
  data: { url: '' },
  async onLoad(options) {
    const dvId = options.dvId
    if (!/^[1-9][0-9]{0,18}$/.test(dvId || '')) {
      wx.showToast({ title: '无效仪表板', icon: 'none' })
      return
    }
    try {
      // requestBiUrl is the host app's authenticated business API wrapper.
      // The backend derives the account from its authenticated user.
      const result = await requestBiUrl({ dvId })
      if (result.success !== true || typeof result.data !== 'string' || !result.data) {
        wx.showToast({ title: result.message || '报表加载失败', icon: 'none' })
        return
      }
      this.setData({ url: result.data })
    } catch {
      wx.showToast({ title: '报表加载失败', icon: 'none' })
    }
  }
})
```

列表页使用相同 web-view，通过业务后端取得列表 URL（不传 dvId）。小程序 app.json 注册预览页面，不使用 custom 导航覆盖微信原生返回。预览页不能是 tabBar 页面。配置微信小程序 web-view 业务域名与实际 HTTPS 证书；如宿主有 CSP 或代理限制，允许官方 SDK 域名。iOS/Android 真机必须分别验收原生返回；当前仓库不包含宿主小程序源码，不能代为注册页面或实际微信真机测试。

## 验证
- 后端：mvn -f core/core-backend/pom.xml -Pstandalone -Dcheckstyle.skip=true test
- 前端：node --test tests/mobile-report-center/*.cjs tests/external-login/regression.cjs tests/auth-session-scope/regression.cjs tests/policy-runtime/regression.cjs tests/scoped-query/regression.cjs tests/session-refresh/regression.cjs tests/canvas-load-error/regression.cjs
- 生产部署后验证真实账号权限、未开启移动布局的报表、手机宽度、列表返回及会话过期；PC 原有工作台和分享流程保持现状。

## 移动端表格自适应展示（Datart 风格）

参考 Datart dev20261031 的 MobilePresentationResolver、MobileTablePresentation：
- 移动报表预览且当前画布为移动布局时，单行至少两个指标的普通表格转换为指标卡，卡片容器宽度不足 340px 时两列，否则三列。
- 有明确排名、一个数值指标及至多一个标识维度时显示排名卡；简单多行维度/指标表显示实体卡。
- 日期明细、透视表、图片字段、合并单元格、表头分组、显式汇总、下钻结果、数据不完整/复杂/超过 100 行的表保留原表格。多行城市数据不在客户端自行加总或计算比例，避免改变统计口径。
- 沿用已授权查询结果、字段显示名称、空值策略、数字格式及原点击事件；不增加取数接口。保留 S2 实例以兼容格式化导出。卡片在现有图表区域内滚动，不修改已保存的移动布局几何；未配置移动布局的仪表板仍需在设计器启用移动布局。
- PC、平板宽屏 PC 画布、编辑器及分享入口保持原表格渲染。

## 编辑会话回归修复

恢复仪表板/大屏路由切换初始化；已保存的资源路由替换不重复装载。旧资源的异步初始化、模板解包、延迟任务、草稿确认须通过当前会话与目标检查。测试接入现有草稿、画布保存冲突处理和发布接口，而非删除原有用例。
