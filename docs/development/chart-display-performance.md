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
