# 独立部署源码收尾与本地验收基线

## 产品边界
保留原社区版业务功能及多用户、权限、组织、系统变量、血缘五项扩展；
不恢复商业插件管理、数据同步、定时报告、定时填报、外部认证或 Redis 运行时。
保留内置 JDBC 驱动及原社区版图表、分享和电子表格所需兼容契约。
新部署使用 MySQL 8 元数据库及外接 StarRocks；不要求历史业务数据迁移。

## 权限验收矩阵（待真实环境执行）
| 资源 | 正向检查 | 拒绝检查 |
| --- | --- | --- |
| 数据源 | 授权者读取元数据、使用、编辑 | 非授权用户不能直接查元数据、连接信息或改配置 |
| 数据集 | 查看、编辑、查询、导出 | 无权限访问、跨组织访问、行列权限和导出绕过 |
| 仪表板、大屏、电子表格 | 查看、保存、分享及原社区功能 | 直接 ID 查询、编辑、导出或认领未登记资源 |
| 组织与用户 | 管理授权组织成员、角色及本地账号 | 越权组织、撤销会话、账号锁定、旧 MFA 挑战 |
| 系统变量 | 管理员配置、按主体生效 | 非管理员读取或修改管理配置、跨组织变量污染 |
| 血缘 | 有权查看的上下游及字段、StarRocks、XLSX | 未授权数据源和数据集、分享访客访问管理接口 |
| 分享 | 按分享范围查看及允许的导出 | 访问管理控制器、扩大分享范围、使用已撤销分享 |

源码已针对上述主要边界进行多轮修改；该矩阵不是通过证明，仍须使用真实账号和 HTTP 请求验证。

## 源码收尾记录
- 公开资源目录同步只可同步已经登记的资源；内部持久化层负责创建目录归属。
- 分享访客不能访问独立企业管理控制器，保留能力信息及策略心跳。
- 行列权限候选主体接口要求指定数据集的 AUTH；现有 PC 页面已经传递 datasetId。
- PC 和移动端登录只执行本地认证、强制改密和 MFA；禁用外部协议请求及平台 SDK 加载。
- 删除外部身份绑定实体/Repository，清理 OpenSAML 运行时字段与直接依赖，保留协议中性 JSON DTO。
- Redis 实现已移除，旧 Redis 专项测试入口不再编译或启动；非 Redis 缓存和 AI 回归保留。

## 审查边界
远程连接已取得完整递归文件目录（无截断）并检查全部 Maven POM，
以及相关登录、授权、缓存和旧协议实现的源码。完整目录清单不等于逐行审查全部源码。
本轮未检出完整仓库到本地，也未执行 Maven、npm、测试或 CI。
全仓引用检查必须在完整 checkout 执行。OpenSAML、Redis 已删除的引用不得重新引入。
原 SDK 兼容契约、未证实可删除的依赖管理项和 npm 包保留至实际依赖图验证。
如果验证发现遗留引用或不兼容，针对证据修复，而不是恢复超出产品范围的功能。

## 本地验收顺序（不触发远程 CI）
1. 在自己的 fork 的 dev20261203 分支拉取代码，执行 `bash package.sh`。构建读取本地 drivers/ 中的原内置厂商 JDBC JAR，MySQL/H2/SQLite 由 Maven 提供，自动准备并核验前端锁，最后校验发行包 JDBC 类，不需要连接数据库。
2. 构建后检查实际 Maven dependency:tree / dependency:analyze、前端依赖图及编译和回归报告；针对实际错误进行必要修正。
3. 把正式 TAR 解压到独立安装目录，配置隔离的空 MySQL 8 元数据库，启动并审核生成的 data/schema/mysql8-baseline.sql（不需要回填源码或重新打包）。
4. 使用同一个正式 TAR 在第二个空测试库复核初始化与重启，验证上述权限矩阵、StarRocks 和原社区版功能。
5. 后续如引入版本化 SQL 升级脚本，由版本维护者同时提供并验证相容的升级前基线；已有库继续校验迁移记录和实体结构。

不使用虚构的依赖锁或手写占位 DDL；不得指向生产数据库进行首次初始化。
仅以实际构建、启动及验收结果作为正式发布的判断依据。

## Retired field-level lineage

The standalone implementation retains resource relationships (physical tables/views, datasets, charts, dashboards and screens), not SQL projections or workbook formula lineage. The old derived projection index is no longer created or updated. Existing databases are not automatically modified to drop that unused table; removing it is an explicit database maintenance decision. Preserve SQL expression validation and ordinary Excel datasource import/export.
