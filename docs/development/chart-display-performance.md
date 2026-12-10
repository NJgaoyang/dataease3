# 图表查询与展示性能整改

## 实现范围

- 首次原生图表挂载后立即 flush 查询，保留后续筛选防抖；桌面首屏图表不等待 IntersectionObserver 通知，屏外加载和导出补齐机制保留。
- 普通已登录会话的原生预览请求独立调度，移动端最多 4 个、PC 最多 6 个同时执行；不等待整组结果，不合并 HTTP 响应。分享、嵌入、代理、桌面及非预览场景沿用原路径。队列发出前核对会话、路由和请求代次，取消仍沿用原 Axios/JDBC 机制。
- Loading 显示延迟 150ms，原请求锁、完成回调和导出等待保持独立。不会人为拖延查询或强制保持动画。
- 原生渲染器只生成一份私有 JSON 请求快照，不再在 API 层重复深拷贝，已有结果行在序列化前剔除；原有浅响应式数据保持。
- G2 已适配图表可在正常取数完成后尝试局部更新，完整非数据配置相等才复用；不支持或配置变化回退完整绘制。S2 仅对完全相同的已授权结果、页码和配置复用已有实例，变更数据仍重绘。
- 移动端排名卡片最大值一次计算；保留隐藏 S2 实例供现有导出使用。
- 后端新增 Server-Timing，查询取消后避免不必要的编码；守卫和响应前权限版本复核不变。在单次查询内缓存权限表达式的存储字段元数据，独立构建 DTO 并继续校验字段归属，不跨请求共享。

## 本地验证

```bash
cd core/core-frontend
node --test tests/chart-performance/regression.cjs tests/chart-viewport-load/regression.cjs tests/chart-data-render-scheduling/regression.cjs tests/scoped-query/regression.cjs tests/policy-runtime/regression.cjs tests/mobile-table-presentation/regression.cjs
```

重新部署后，在浏览器控制台启用本地采样（本标签页有效）：

```js
sessionStorage.setItem('de.chart.performance', '1')
location.reload()
```

打开仪表板后查看：

```js
console.table(performance.getEntriesByType('measure')
  .filter(e => e.name.startsWith('de-chart:'))
  .map(e => ({ phase: e.name, start: Math.round(e.startTime), ms: Math.round(e.duration) })))
```

阶段：viewport-wait 是已准备查询等待可视区域的时间，request-queue 是并发排队，request-to-decoded-response 含排队、Axios/认证、服务器和解码，query-to-render-ready 是组件完成回调，query-to-next-paint 是随后两个动画帧的近似可见时间（不是逐像素证明；隐藏页可能没有记录）。失败或过期查询可能也有请求阶段记录。Network 的 getData 响应 Server-Timing 提供 de-auth、de-calc、de-encode、de-recheck；de-calc 包含计算及 SQL，不等同于 StarRocks 单独 SQL 时间。不要相加重叠阶段。

关闭诊断：sessionStorage.removeItem('de.chart.performance')。

## 后续边界

真正的后端批量 HTTP 查询接口尚未接入。当前每个图表独立保留授权、HMAC、策略响应头和 JDBC 请求 ID；批处理需要设计逐项安全上下文、结果与取消隔离及不被慢图表拖累的传输方式，不能直接在同一请求中并行调用单图表方法。现有 StarRocks 同会话、同图表、同 SQL 的 QueryResultReuse 已提供可选并发复用（默认关闭，TTL 为 0 不复用已完成结果），需通过本地隔离测试后再开启。S2 变更数据的实例复用、动画策略、移动端屏外渲染与完整浏览器性能对比仍需验证和后续实现。本轮不宣称消除全部等待或量化提升。


## 第二阶段：移动端及表格增量更新

- 独立 mobile.html 报表预览中的原生仪表板图表使用已有可视区域调度；编辑态、插件、大屏及普通移动端其他入口不扩大范围。图片/PDF 导出继续先补齐屏外图表。
- 适用的移动端指标卡、排名卡和实体卡直接渲染 HTML，独立 preview 不再同时创建隐藏的 S2；普通明细导出仍走后端，透视表及格式化 Excel 保留 S2。改变图表类型或卡片回退表格仍完整绘制。
- 普通 S2 明细/汇总表在字段元数据、非数据配置及分页完全一致且不含钻取、冻结、合并、汇总行、条件格式、排序、自动换行和图片列时，复用实例并调用 setDataCfg/render。其他情况完整重建。等本轮 render 结束才结束该轮回调；旧渲染不能登记为新实例。
- 已适配的 G2 图表在移动报表首次绘制或系统减少动态效果偏好下，关闭对应数据 mark 的动画，保持交互和配置；普通 PC 默认动画不变。该实例的动画设置会继续用于后续渲染，下一次完整重建按场景重新决定。
- QueryResultReuse 增加等待期间的本请求取消检查；发行配置支持 DATAEASE_QUERY_REUSE_ENABLED、DATAEASE_QUERY_REUSE_TTL_MS 环境变量。仍默认关闭，TTL=0 是只合并并发相同查询，不缓存已完成结果。必须先完成本地安全与负载回归再启用。
- 本轮未新增批量 HTTP API。多个独立 HTTP 请求并发调度并非真正的批量请求。真正批量化需要逐项独立授权、权限版本、JDBC 请求 ID 和取消，以及流式响应协议；在未验证这些安全边界前不启用。

新增测试：
```bash
cd core/core-frontend
node --test tests/chart-performance/remaining-regression.cjs tests/chart-viewport-load/regression.cjs tests/mobile-table-presentation/regression.cjs tests/chart-performance/regression.cjs
```


## 第三阶段：参照 Datart 的批量图表查询

新增 `POST /chartData/getData/batch`，请求为 `[{requestId, chart}]`，响应为原 API ResultMessage 外壳内的 `{available, items:[{requestId,code,msg,data}]}`。requestId 为每项独立的 32 位小写十六进制 ID，不是 HTTP 请求头中的批次 ID。正常登录的原生仪表板预览自动收集请求，16ms 窗口、PC 每批 4 项、移动端每批 2 项、最多 2 个并发批次。单独一项走原 API；完全相同且仍在队列内的请求共享一项，响应复制后供多个消费者独立处理。

后端最多 8 项/批、8 个工作线程、64 个排队任务、8 个同时接纳批次；单批超时默认 90 秒，限制在 5–120 秒。服务端采用原 getData 授权及数据处理逻辑，逐项隔离线程身份、取消 ID 和异常，整个批次结束再核验统一权限版本。只共享批次内不可变的角色、组织及豁免判断，不共享可变行列规则、数据结果或 JPA 实体。普通用户和管理员仍按原 RBAC 和行列权限执行。分享、代理、嵌入、导出及模板图表不使用此接口。

这是 Datart 式 JSON 集合响应，**不是流式返回**。不同批次可独立完成，同一批次内仍等待最慢项；小批次用于限制这一影响。后端尚未实现 NDJSON 或逐项流式协议。服务器主动关闭批量功能时明确返回 available=false，前端回退单项请求；网络异常、权限失败、协议异常、过载不自动重试。

新版发行配置默认开启 `dataease.query.batch.enabled`，旧外置配置缺少该项时后端默认关闭，需在 dataease.query 下增加：
```yaml
batch:
  enabled: true
  timeout-seconds: 90
```
也可在启动进程环境设置 DATAEASE_QUERY_BATCH_ENABLED=false 关闭新版发行配置中的批处理。相同 StarRocks SQL 的服务端合并仍由原 query.reuse 配置单独控制，未自动开启。

本地回归：`node --test tests/chart-performance/batch-regression.cjs`；Java 新增 ChartBatchServerTest、ChartBatchContextTest、BatchPermissionReadScopeTest，结合既有 PermissionManageSecurityTest、QueryPolicyGuardTest、JdbcQueryCancellationTest、QueryResultReuseTest。真实数据库上还需对系统管理员、组织管理员、不同组织/角色的行列结果与单查询逐项比对，并进行权限撤销、取消、慢图表和负载测试。


## 第四阶段：社区版应用启动链路

- 商业 XPack 状态固定为关闭；前端兼容 API 不再发送 HTTP 请求。保留旧后端接口供外部旧客户端使用。社区能力继续由 /community/capabilities 提供，同一初始化中的并发调用共享请求，失败可以重试。
- HMAC 初始化直接读取 /perSetting/hmac/info，不再以商业授权状态推断社区安全设置；只有明确的 enabled=false 才允许不签名，网络或协议异常继续拒绝请求。
- 请求超时配置从同步 XHR 改为异步获取；配置尚未返回时保持原有 100 秒兜底值，随后更新 Axios 默认超时及 window._de_get_time_out。
- PC 冷启动通过 GET /community/query-policy/bootstrap 一次获取授权菜单、已验证身份的管理员标识与 broad 版本。后端捕获并复核权限快照，前端核对用户和组织、完成资源树后再次读取版本；不缓存授权快照到持久化存储，不删除心跳、取消或结果返回前的守卫。移动端现有路径保留。无菜单权限的空资源树请求不再发出。
- 回归验证仍需在本地运行，尤其是匿名启动、HMAC 开启/关闭、普通用户/系统管理员/组织管理员、切换组织、权限撤销以及首次路由。

### Startup follow-up

- Menu reads now reuse role IDs, catalog rows and grants within one menu response only; the existing evaluator, reserved-menu rules and administrator checks are retained.
- `chartQueryBatch` in community capabilities lets authenticated dashboard reads skip the batch opt-out round trip when batching is disabled. Unknown capability values retain existing compatibility behavior.
- The desktop export drawer is loaded only on its first use rather than at application mount.
- Legacy batch response still waits for all items; new builds use the progressive protocol below by default when batching is enabled.

## 第五阶段：按完成顺序领取图表结果

保留旧 `POST /chartData/getData/batch` 接口。新版前端使用能力标志 `chartQueryProgressive`：
- `POST /chartData/getData/batch/start` 接纳同一批次，返回随机批次句柄。
- `POST /chartData/getData/batch/poll` 仅返回已完成项，单次等待最多 750ms；最后一页 `done=true`。
- `POST /chartData/getData/batch/close` 取消剩余项；废弃句柄到期清理。仍可按原 requestId 取消单图表。
- 每次领取重新校验原会话、组织、权限版本；所有端点沿用普通 JSON/HMAC 请求，未引入 SSE。错误不触发 SQL 自动重试。
- PC 最多 8 个未返回查询、移动端最多 4 个，最多 4 个正在领取的批次。已返回项释放查询额度，不必等待整批结束。后端保持原有线程及接纳上限。

```yaml
batch:
  enabled: true
  progressive-enabled: true
  timeout-seconds: 90
```

如需比较旧批量模式，配置 `DATAEASE_QUERY_BATCH_PROGRESSIVE_ENABLED=false`；如需独立单请求对照，配置 `DATAEASE_QUERY_BATCH_ENABLED=false`。三种模式均遵守相同授权，实际性能需用相同报表、相同用户、相同 StarRocks SQL、相同网络和冷热缓存条件对比。逐项返回减少慢图表拖累，不等于保证总 SQL 执行时间下降。

测试：`ChartBatchServerTest`、`tests/chart-performance/batch-regression.cjs`、`tests/chart-performance/progressive-regression.cjs`。
