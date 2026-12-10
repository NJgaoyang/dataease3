# 社区版生产稳定性验收（第四轮性能优化之后）

基线：dev20261207 / 5b4f9e8。冻结性能目标，不扩大功能范围。生产节点只做只读观察；权限变更、数据集修改、并发及故障注入必须在独立数据库、独立测试账号及测试报表环境中运行。不得使用生产管理员令牌进行压测。

## 本轮源码整改

- 数据集批量详情、SQL 参数及原始字段详情：先捕获策略版本，再校验资源权限和读取，发布前复核会话与策略版本。权限变化时拒绝旧结果。
- 字段保存及删除：事务内先锁定策略版本、确认当前身份，再执行资源检查；数据集字段删除校验组织归属并更新数据集版本，图表计算字段变更推进业务版本。失败回滚。
- 跨请求版本缓存：同时区分全局与安全版本，计入关联 SQL、计算表达式、描述和语义快照的字符串开销；超出单项预算不缓存，过期清理及并发 clear 防止旧 loader 回填。不缓存业务结果或授权结论。内存预算是保守估算，并非 JVM 精确堆占用。
- JDBC 取消：同一逻辑请求重复取消不重复调用驱动；仅忽略 MySQL 兼容驱动 HY000/1094（线程已不存在）的竞态，其他驱动错误仍报告。取消标记依然拒绝后续语句与结果。
- 新增回归：元数据授权顺序、字段删除版本锁、超大元数据、在途 loader 与 clear 竞争、JDBC 重复取消及意外异常、流式交付途中撤权。

## 验收矩阵（尚未执行端到端）

| 编号 | 验收用例 | 验收条件 |
|---|---|---|
| A01 | 系统管理员读取两个组织的资源及数据 | 无需单独授权，合法资源全局可读；写入按资源所属组织切换 |
| A02 | 组织管理员访问本组织、其他组织 | 本组织资源免授权及行列限制；其他组织拒绝 |
| A03 | 自定义角色的资源、行列权限 | 不授予即拒绝；授权后仅可见相应行列，计算字段不能绕过限制 |
| A04 | 数据集、仪表板、大屏的查看、创建、编辑、复制、分享、删除、授权及导出 | 分别验证允许与拒绝；前端隐藏按钮不能替代后端授权 |
| A05 | 同图表执行联动、钻取、明细及筛选枚举 | 所有查询遵守同一身份、行列策略 |
| A06 | 分享访问、过期、撤销、跨资源替换参数 | 仅允许已发布且在分享范围中的资源；禁止借分享执行管理接口 |
| A07 | 会话撤销、账号禁用、组织移除、角色撤权 | 正在执行的 SQL、分帧返回、导出和下一次查询均拒绝过期身份 |
| A08 | 版本缓存开启后修改数据集、字段、数据源、系统变量、角色及行列权限 | 不返回旧版本结果；同事务失败不推进已提交版本 |
| A09 | 同用户不同会话、同组织不同角色、不同组织相同资源请求 | 无串数据、串权限或旧请求覆盖 |
| A10 | 同一报表多用户同时刷新、切换、取消、断流 | 无线程泄漏或重复查询；拒绝/取消与异常可区分；队列恢复正常 |
| A11 | 16、32 个图表的混合仪表板及滚动懒加载 | 图表完整、没有重复结果；首屏记录成功、后续渲染和取消可解释 |
| A12 | 长期运行及数据库断开恢复 | 监测 JVM 堆、RSS、GC、JDBC 池、批次线程/队列、会话与监控存储；恢复后无旧身份或旧结果 |

## 本地源码验证

从干净的最新分支执行：

```bash
cd /root/dataease3
git pull --ff-only origin dev20261207
mvn -o -f core/core-backend/pom.xml test -Dcheckstyle.skip=true
bash scripts/verify-standalone-source.sh
cd core/core-frontend
node --test tests/report-performance/regression.cjs tests/chart-performance/*.cjs tests/chart-data-render-scheduling/regression.cjs tests/chart-viewport-load/regression.cjs tests/community-startup/regression.cjs
```

环境需先有已安装的 SDK Maven 依赖与前端 node_modules。若依赖或测试失败，先修复，再重新打包；不要使用旧发行包冒充新版本。禁止触发 CI。

## 隔离环境压测建议

用至少三种测试身份（系统管理员、组织管理员、自定义角色），两个独立组织和已知的测试数据集。首先单用户验证行列结果与分页总数，再进行 1/5/10/20 个同时访问用户、每阶段 5 分钟的阶梯测试；达到持续失败、权限泄露、数据库超时或资源异常即停止。随后以业务实际典型并发运行 2 小时观察趋势，再做 24 小时验收。每阶段记录 p50/p95/p99、成功/拒绝/取消数、SQL/HTTP 次数、内存/GC、连接池等待与队列恢复。阈值应按测试环境容量与业务 SLA 确定，不能仅用一次最快样本代替。测试结束清理独立账号、数据集和报表。

## 验证状态

开发机远程连接离线，本轮仅在 GitHub 完成源码整改及新增测试；没有执行 Maven、前端测试、生产打包或部署，没有实际新增压测、普通用户越权验证和长期运行结果。此前 389 项后端与 67 项前端通过属于 5b4f9e8 基线，不能作为本轮提交的测试结果。

## node1 本地生产稳定性整改与回归（2026-12-10）

基于 aa4eb748，node1 工作区快速前进后进行源码修改；不改变原 RBAC 角色模型、单机部署模式和 StarRocks 查询架构。

### 新增整改

- 画布关联：联动、跳转、外部参数读取区分草稿管理权限和发布态读取权限；联动目标查询限定 sceneId，草稿图表修改校验图表与画布归属；原始字段、SQL 变量和数据集定义读取要求数据集 MANAGE（与现有原始数据集字段接口一致）。
- 写操作：草稿关联、画布创建、保存、发布、恢复、复制、移动和删除先获取策略变更锁并验证实时会话；关联修改推进业务版本。分享开关、链接属性、访客权限和 Ticket 写入同样先验证实时会话。保持公开分享创作者及访客隔离原规则，不扩张匿名访问范围。
- 长期运行：分享开关使用固定 256 个锁条带替代无界 Map；会话、MFA 和审计历史删除使用显式批量 JPQL，避免逐实体加载（数据库大量历史积压时的删除耗时仍须验收）；性能监控每次最多清理 1000 条过期记录，满批次时下一次 flush 继续，避免持续积压。
- 前端：旧联动请求传递正确的画布 ID 和草稿表标识。Node 回归补齐真实查询快照依赖、模拟渲染帧和监控边界；移除仅针对已退役定时报告表单的断言，保留实际筛选器规则回归及退役功能不存在检查；MFA 浏览器用例完整保留在 browser.cjs，并同步 Playwright 配置。没有为通过测试屏蔽现有业务断言。

### 18 项审查及证据

| 编号 | 专项 | 本地源码/自动化证据 | 仍需验收 |
|---|---|---|---|
| 01 | 系统管理员全局资源权限 | AdministratorDataPolicyTest、ResourceAuthorizationServiceTest | 两组织真实资源端到端 |
| 02 | 组织管理员本组织隔离 | AdministratorDataPolicyTest、EnterpriseRoleScopeTest、ExportOrganizationScopeTest | 真实多组织、切换会话 |
| 03 | 自定义角色 RBAC | ResourceAuthorizationServiceTest、CustomRoleLifecycleTest、custom-rbac 回归 | 管理端角色授权及撤权 |
| 04 | 数据源、数据集资源权限 | DatasourceLifecycleBoundaryTest、DatasetTreeMetadataAuthorizationTest、DatasetFieldServerPolicyTest | 真实数据源/数据集操作 |
| 05 | 行列权限及计算字段 | RowPolicyIdentityTest、PermissionManageSecurityTest、BatchPermissionReadScopeTest | StarRocks 真实结果与导出逐行比对 |
| 06 | 联动、钻取及明细 | VisualizationAssociationBoundaryTest、DatasetDataServerPolicyTest；本轮加固关联接口和原始字段读取 | 浏览器配置及行列策略全链路 |
| 07 | 仪表板、大屏保存和发布 | VisualizationDraftMetadataTest、canvas-edit-session 相关独立浏览器用例、editor-resource-permission 及 editor-draft-recovery Node 回归；本轮统一写入锁顺序 | 浏览器保存、发布、刷新、恢复，特别是新建图表及关联设置 |
| 08 | 复制、分享、导出、删除 | VisualizationViewCopyTest、ImportReferenceRemapperTest、ChartExportIdentityTest；本轮写入锁前置 | 真实资源引用与导出文件 |
| 09 | 分享过期、撤销和访客 | ShareExpiryBoundaryTest、ShareTicketActivationTest、ShareVisitorPermissionManageTest、SharePolicyBoundaryTest；本轮分享写入实时会话复核 | 公共链接、Ticket、撤销端到端 |
| 10 | 会话撤销和用户禁用 | QueryPolicyGuardTest、QueryIdentityReaderTest、SessionRotationTest、ExportSessionBoundaryTest、ChartBatchServerTest | 实际查询与下载期间撤权 |
| 11 | 缓存失效 | DataPolicyRevisionTest、ChartBatchContextTest、QueryResultReuseTest、SysVariableScopeTest | 实际并发修改权限、数据集、系统变量 |
| 12 | 多用户多组织并发隔离 | ChartBatchServerTest、BatchPermissionReadScopeTest、scoped-query Node 回归 | 多账号真实并发压测 |
| 13 | JDBC 异常、取消与恢复 | JdbcConnectionRecoveryTest、JdbcQueryCancellationTest、JdbcResultReadTest | StarRocks 断连和恢复 |
| 14 | 线程池、连接池、队列 | ChartBatchServerTest、PerformanceMonitorTest | 真实池占用、超时、队列恢复 |
| 15 | 16、32+图表 | chart-performance、report-performance、chart-viewport-load 等 Node 回归 | 真实报表、真实浏览器首屏与滚动加载 |
| 16 | JVM/GC/缓存长期稳定 | ChartBatchContextTest；本轮分享锁存储固定容量 | JVM、RSS、GC、线程趋势及 24h |
| 17 | 历史会话、监控清理 | 本轮改批量 JPQL，PerformanceMonitorTest 覆盖清理积压，ShareExpiryBoundaryTest 覆盖锁容量和撤权 | 大量过期记录、事务耗时、清理吞吐及索引检查 |
| 18 | 完整编译及生产验收 | 本地 Maven 编译、402 项后端测试；470 项 Node 回归通过、1 项可选基线跳过；源码检查通过 | 前端生产构建、真实浏览器、独立数据库、多用户及长期验收 |

上述测试是本地代码验证，不表示 A01–A12 端到端验收完成。未重新打包、未改动正在运行的生产实例，也未主动执行 GitHub Actions。MFA Playwright 未执行，node1 未发现仓库内可用 Playwright CLI 或 Chrome 可执行文件。前端全量 ESLint（npm run lint:check）通过。
