# Playwright 浏览器复现与回归

工具独立于 `core/core-frontend`，不改变前端业务依赖或构建。CLI 用于探索和复现，Playwright Test 用于保存可重复执行的回归。两个工具均为 Apache-2.0 许可，具体版本固定在本目录的 `package.json` 和 `package-lock.json`。

## 安装与自检

需要 Node.js 20+、npm 和本机 Google Chrome。所有命令从仓库根目录执行：

```sh
npm --prefix tests/browser ci
npm --prefix tests/browser run test:smoke
```

自检自动启动仅监听 `127.0.0.1:4188` 的静态页面，验证浏览器启动、页面加载、输入、点击和断言，结束后关闭页面服务。它不连接业务后端，也不代表 DataEase 功能回归通过。端口冲突时可设置 `PLAYWRIGHT_DEMO_PORT`。

默认复用本机 Chrome，不自动下载浏览器。Test 可通过 `PLAYWRIGHT_CHANNEL=msedge` 改用已安装的 Edge。若 CI 使用 Playwright Chromium，先在本目录执行 `npm exec -- playwright install chromium`，再设置 `PLAYWRIGHT_CHANNEL=chromium`。CLI 的浏览器选择独立配置，默认 Chrome，可在 `open` 时指定 `--browser=msedge`。

## 使用 CLI 复现

确保目标开发或测试服务已就绪。本工具不启动 DataEase 后端或执行数据库迁移。

```sh
npm --prefix tests/browser run cli -- -s=tapd-1077724 open http://127.0.0.1:7070
npm --prefix tests/browser run cli -- -s=tapd-1077724 find 登录
npm --prefix tests/browser run cli -- -s=tapd-1077724 snapshot
# 从快照取得目标 ref 后执行 click/fill，或使用稳定的 role/CSS 定位器。
npm --prefix tests/browser run cli -- -s=tapd-1077724 console error
npm --prefix tests/browser run cli -- -s=tapd-1077724 close
```

每条缺陷使用不同的 `-s=` 会话名，所有命令带上同一会话名。`open` 默认无头；需要可视操作时加 `--headed`。CLI 使用独立、非持久化浏览器上下文，不使用个人 Chrome 用户资料。

配置位于 `.playwright/cli.config.json`。快照及控制台等输出写入 `output/cli/`，终端显示文件路径；优先 `find` 或局部 `snapshot`，只读取相关片段。已知操作可合并为一条 `run-code`，只返回必要结果。按需截图，避免每个动作后全页截图；不要把完整快照反复读回上下文。

CLI 自检可使用静态演示页。在一个终端启动：

```sh
npm --prefix tests/browser run demo
```

另一个终端执行：

```sh
npm --prefix tests/browser run cli -- -s=tooling open http://127.0.0.1:4188
npm --prefix tests/browser run cli -- -s=tooling run-code 'async page => { await page.getByLabel("测试内容").fill("CLI 已就绪"); await page.getByRole("button", { name: "显示内容" }).click(); return await page.getByLabel("显示结果").textContent(); }'
npm --prefix tests/browser run cli -- -s=tooling close
```

完成后在演示页终端按 Ctrl-C 停止服务。不要使用 `close-all` 或 `kill-all` 影响其他任务的浏览器。

## 使用 Test 回归

```sh
# 工具自检 + 可选应用冒烟；未设置应用 URL 时明确跳过应用用例。
npm --prefix tests/browser test

# 仅访问已经启动的指定环境，不会自动启动完整产品。
PLAYWRIGHT_BASE_URL=http://127.0.0.1:7070 npm --prefix tests/browser run test:app

# 定向运行、调试及查看报告。
npm --prefix tests/browser test -- --project=tooling
npm --prefix tests/browser run test:smoke -- --headed
npm --prefix tests/browser run report
```

应用冒烟只验证 HTTP 导航、`#app` 挂载及挂载期间未捕获的页面脚本异常，不验证登录成功或任何业务流程。`PLAYWRIGHT_APP_PATH` 可指定入口路径，例如 `/panel.html`。

`playwright.config.mjs` 使用单 worker，默认不重试，CI 重试一次。终端使用 dot 简短报告，HTML 报告保存在 `output/report/` 且不会自动打开。成功用例不保留截图、trace；失败时保留截图及 trace 到 `output/test-results/`，默认不录视频。失败后先查看断言和错误摘要，需要时再查看对应截图、trace。

新增业务回归时，将用例放在 `specs/`，并在配置中为实际项目增加明确的 `testMatch`；不要让应用用例误入工具自检项目。可按缺陷号建立文件，如 `tapd-1077724.spec.mjs`。优先 `getByRole/getByLabel` 等稳定定位，确有必要才给业务组件补 `data-testid`。回归必须包含能在修复前失败、修复后通过的行为断言；纯后端问题优先 Java 定向测试。

## 登录状态和输出

确需复用登录状态时，使用测试账号手动登录并保存到被忽略的 `.auth/`：

```sh
mkdir -p tests/browser/.auth
umask 077
npm --prefix tests/browser run cli -- -s=login open http://127.0.0.1:7070 --headed
# 在独立浏览器中完成登录后保存；路径相对 tests/browser。
npm --prefix tests/browser run cli -- -s=login state-save .auth/local.json
npm --prefix tests/browser run cli -- -s=login close
PLAYWRIGHT_BASE_URL=http://127.0.0.1:7070 PLAYWRIGHT_STORAGE_STATE=.auth/local.json npm --prefix tests/browser run test:app
```

`.auth/`、`output/`、CLI 临时输出、`.env*` 和 `node_modules/` 均被本目录 `.gitignore` 排除；`package-lock.json` 单独纳入版本管理。登录状态、快照、请求详情、截图和 trace 可能包含凭据或业务数据，不提交这些产物，也不要直接把原始内容贴到 TAPD 或公开报告。

## 参考

HMAC 协议回归使用 `playwright.hmac.config.mjs`，夹具仅监听 `127.0.0.1:4197`。需通过 `HMAC_EXCHANGE_FIXTURE_CP` 指定提供合成响应的 Java 夹具 classpath；测试加载实际签名模块，分别在安全上下文和映射至本机的普通 HTTP 域名 hmac-http.test 下，校验跨语言封装互通、签名兼容、缓存及失败拒绝行为。设置 `HMAC_FIXTURE_BUILD_DIR` 可对已生成的独立生产混淆产物运行同一组测试；不连接业务数据库或真实网关。`hmac-errors.spec.mjs` 另加载实际 Axios service，使用合成网关响应验证签名失败提示、拒绝状态及登录/权限/网络错误区分，不替代真实网关验签验证。

- [Playwright CLI](https://playwright.dev/docs/getting-started-cli)
- [Playwright Test 配置](https://playwright.dev/docs/test-configuration)
- [命令行运行测试](https://playwright.dev/docs/test-cli)

## MFA 重复提交回归

```sh
npm --prefix tests/browser test -- --config=playwright.mfa.config.mjs
```

独立配置启动 `127.0.0.1:4190` 的 Vite 组件夹具，加载主工程真实 `MfaStep.vue`、Vue 和 Element Plus，复用主前端已安装依赖，不运行主应用构建插件。测试替换 API、路由、Store 和国际化边界，使用合成挑战与 Token，通过 Playwright 拦截响应并控制返回时机，不连接业务后端。

覆盖一次回车、长按回车、同步连续点击、回车后点击、校验失败后重试、过期挑战拒绝、成功后页面卸载前的防重、移动端成功事件、个人资料绑定及卸载清理。修复前“一次回车”用例实测收到两条请求，修复后应为一条。全局和个人 MFA 策略由后端判定，进入本组件后使用相同提交路径；这里不验证真实全局配置、TOTP、缓存或实际 Token 鉴权。

## 阈值告警接收对象标签字号回归

```sh
npm --prefix tests/browser test -- --config=playwright.threshold-tags.config.mjs
```

独立配置启动 `127.0.0.1:4194` 的组件夹具，加载 V3 真实 `ThresholdWarnForm.vue`、接收人组件和 Element Plus。仅替换候选查询、国际化以及与本次字号检查无关的图标和富文本边界；候选数据均为合成数据，不连接业务后端、不发送或保存告警。

覆盖 1440px 和 960px 视口下的接收人、邮件、飞书群、国际飞书群及 Webhook 选中标签字号，群组下拉候选字号、四项多选、长名称与删除标签。修复前两个用例均在期望 12px、实际 14px 的群组标签断言失败；修复后均通过。这是实际组件的浏览器回归，不代表完整登录、权限、后端群组连接或生产构建已验证。

CLI 可先运行 `node tests/browser/fixtures/threshold-tags/server.mjs`，再从 `tests/browser` 使用独立会话打开上述地址。测试启动器默认要求端口未被占用；确需复用手动启动的本夹具时设置 `THRESHOLD_TAGS_SERVER=1`。

## 水印间距回归

```sh
npm --prefix tests/browser test -- --config=playwright.watermark-spacing.config.mjs
```

独立配置不启动应用服务，通过主前端已安装的 TypeScript 提取并执行真实水印 DOM 渲染函数，在浏览器内使用合成容器和水印文字。覆盖单行、单列、极小容器、普通画布和长仪表板的坐标有效性与覆盖范围，不连接业务后端，也不验证用户 API 或整页水印权限。

## div 嵌入插件图标回归

```sh
npm --prefix tests/browser test -- --config=playwright.plugin-icon.config.mjs
```

独立夹具监听 `127.0.0.1:4198`，加载实际 `installDirective` 和 `Icon.vue`，按嵌入入口的共享注册流程挂载 Vue 应用。仅替换无关的交互权限 Store，使用合成 SVG，不连接业务后端。覆盖插件 SVG 显示、更新，以及脚本和事件属性净化。缺少共享净化指令注册时，图标容器为空，显示用例失败。此回归不代表旧插件包的 HMAC 请求兼容性或完整仪表板编辑已验证。

## 插件 Axios 兼容回归

```sh
npm --prefix tests/browser test -- --config=playwright.plugin-axios.config.mjs
```

夹具监听 `127.0.0.1:4196`，加载实际插件 Axios 适配层及 HMAC V2 客户端，通过合成 RSA-OAEP/AES-GCM 密钥信封和独立的服务端 HMAC 计算验证请求签名。认证 Store、刷新与提示边界使用合成状态，不连接业务后端。覆盖旧插件拦截器之后签名、响应结构、CAS/OIDC 路径、div 嵌入和代理/分享上下文、绝对地址与嵌套实例、HMAC 关闭及初始化失败、外部地址隔离、上传/Blob、自定义 adapter 和取消。该回归不替代实际部署后的完整登录刷新及全部第三方插件兼容验证。

## 已部署服务保存发布专项验收

在 node1 的测试环境（默认 `http://127.0.0.1:8100`）执行：

```sh
python3 scripts/verify-publication-live.py
```

终端交互输入已授权测试管理员账号和密码；密码不写入文件、命令行参数或日志。使用真实 Chromium 登录，创建两个独立的空白测试仪表板、测试大屏及数据集和数据源文件夹，检查发布后菜单版本一致性、真实编辑页连续十次保存发布、布局变更后的独立发布、旧链接重新打开、无关仪表板心跳及冷导航，并检查独立资源删除后无关报表保持挂载。仅清理由本次创建且名称一致的测试资源；文件夹存在子项时拒绝清理。失败输出阶段与保留的测试资源 ID，不保留截图、trace 或响应数据。需要已安装 Playwright 与 Chromium。此验收会写入临时测试资源，不能直接用于未经授权的生产环境；不覆盖原生数据集图表查询、真实小程序或持续压力测试。

真实环境发布验收结束后生成 `tests/browser/output/publication-live-last.json`（不提交 Git）。报告记录每个测试阶段、浏览器主文档导航、权限验证原因、心跳请求协议与版本，以及保存发布前后的安全版本和报表版本。它不会记录登录密码、Token、完整响应、截图或业务数据。无关报表的整页刷新自第一次保存发布开始检查，使用文档导航和 performance.timeOrigin 区分整页刷新与同文档路由变化。

资源删除隔离使用服务端依赖检查：确定独立的资源使用独立删除版本；存在外部引用、材料依赖或未知引用时保留全局安全失效。只有经过授权范围验证的普通只读报表可忽略无关删除；分享、嵌入及无法验证范围的场景保守重新校验。所有删除仍推进数据查询保护版本。上述真实验收不替代实际图表查询及并发压力测试；后者使用 `python3 scripts/verify-permissions.py --write-tests --extended --workers 4 --soak-seconds 300`，仅在授权测试环境执行。

权限验收脚本 scripts/verify-permissions.py 完成或异常退出时写入 tests/browser/output/permission-live-last.json（本地权限 0600，原子替换）。记录断言名称、通过/失败、固定 HTTP 状态与耗时、扩展覆盖和退出码，不记录请求/响应正文、登录凭据或分享链接。并发失败附带 HTTP/业务状态分布，便于区分权限拒绝、版本冲突和返回数据断言错误。每次覆盖上一份报告；如需保留历史，请在本地复制报告。

### 工作台白屏和启动恢复专项

运行 `cd tests/browser && ./node_modules/.bin/playwright test --config playwright.startup-recovery.config.mjs`。测试使用真实入口 HTML 和启动恢复脚本、隔离的模拟入口资源，覆盖十次页面刷新、资源缺失、启动失败、版本/权限错误、网络异常、超时与编辑器防误刷新。不访问实际业务报表。源码测试 `cd core/core-frontend && node --test tests/startup-recovery/regression.cjs tests/route-config-parallel/regression.cjs` 覆盖真实权限刷新代码的版本校验和有限重试；部署后仍需验证真实登录及工作台入口。

### AI 报表真实预览与只读权限检查

使用独立配置 `playwright.ai-report-quality.config.mjs`，只连接已有的同源开发环境。先在同一组织准备合成数据和测试登录状态，使用简体中文界面。数据集名称需唯一且在授权列表内，收入和成本为不同的物理数值字段，地区为文本字段。不要在夹具、命令行或日志中填写 Token、业务数据或客户信息。登录文件保存在已忽略的 `.auth/` 目录，测试不会替用户登录或变更授权。

从仓库根目录执行，先设好开发地址和基准角色，再按需增加测试角色或启用模型。未提供某组登录状态时，该组明确跳过。基准角色应拥有 AI 报表菜单、目标数据集及两个数值字段的访问权。

```sh
export AI_REPORT_QUALITY_DEV=1
export AI_REPORT_LIVE_URL=http://127.0.0.1:8100
export PLAYWRIGHT_STORAGE_STATE=.auth/ai-author.json
export AI_REPORT_DATASET=验收经营数据
export AI_REPORT_QUALITY_REVENUE=收入
export AI_REPORT_QUALITY_COST=成本

# 以下三个独立测试只读取界面及授权元数据，不请求模型。
export AI_REPORT_QUALITY_MENU_DENIED_STATE=.auth/no-ai-menu.json
export AI_REPORT_QUALITY_DATASET_DENIED_STATE=.auth/no-target-dataset.json
export AI_REPORT_QUALITY_CONTROL_DATASET=验收对照数据
export AI_REPORT_QUALITY_COLUMN_DENIED_STATE=.auth/no-cost-column.json
npm --prefix tests/browser test -- --config=playwright.ai-report-quality.config.mjs

# 显式允许一次真实报表规划流程及原生查询。示例预期值需改为该身份授权行的 SUM(收入) - SUM(成本)。
AI_REPORT_QUALITY_MODEL=1 AI_REPORT_QUALITY_REGION=地区 AI_REPORT_QUALITY_EXPECTED=30 \
  npm --prefix tests/browser test -- --config=playwright.ai-report-quality.config.mjs --grep 派生指标
```

无菜单角色应能进入工作台但没有 AI 报表菜单。无数据集权限角色须保留 AI 菜单和对照数据集权限。列权限角色应能读取同一数据集及收入列，成本列需隐藏。测试分别比较入口、授权数据集列表与授权字段列表，未通过页面登录或缺少对照项会失败。权限检查不替代直接接口拒绝、会话撤权及完整行列权限验收。

模型用例核对原生指标卡预览的字段名、真实返回值和页面展示值，检查公式中两个业务字段名称及降序、多选、查询、重置和清除方案。预期值填写接口返回的精确十进制文本，不带千分位。执行前确认测试环境允许将合成字段名发给已配置模型，可能产生模型费用及正常会话、审计记录。测试不会保存草稿、修改数据集或发布，关闭截图、录像和 trace，不保留失败输出文件。该检查不覆盖生成后实际编辑、保存重开及发布后的交互。

同一配置也可以单独打开已经存在的原生测试草稿，使用 `AI_REPORT_NATIVE_EDITOR_PATH` 指定同源编辑页路径（`/#/dashboard?resourceId=…` 或 `/#/dvCanvas?dvId=…`），`AI_REPORT_NATIVE_EDITOR_TITLES` 传入可见且唯一的测试图表标题 JSON 数组。沿用上面的开发地址、开发环境开关和授权角色登录状态。仅运行此项无需模型开关及数据集名称。示例中的资源 ID 和标题需改为现有测试草稿的真实值。

```sh
AI_REPORT_NATIVE_EDITOR_PATH='/#/dashboard?resourceId=123' \
AI_REPORT_NATIVE_EDITOR_TITLES='["验收收入","验收成本"]' \
  npm --prefix tests/browser test -- --config=playwright.ai-report-quality.config.mjs ai-report-native-editor.live.spec.mjs
```
