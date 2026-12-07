# 构建与验证

选择构建或验证命令、完成修改后的检查前读取本文；全局边界见 [AGENTS.md](../../AGENTS.md)。命令默认从仓库根目录执行，前端命令另有说明。

先选择最小但有意义的验证，再根据依赖影响扩大范围。纯文档或低风险样式改动不要求新增测试；查询、权限、迁移、字段更新等行为改动应尽量增加能复现问题的回归验证。

## 修改后的格式化与检查

- 完成修改后，交付前按文件类型执行项目已有的格式化与检查，仅处理本次任务修改的文件；不能依赖编辑器保存操作触发格式化。
- JS、TS、JSX、TSX、Vue、CSS、SCSS、Less、HTML、JSON、JSONC、Markdown、YAML 等 Prettier 支持的文件，使用所属模块已安装的 Prettier，遵循该模块配置及忽略规则。缺少适用配置时沿用现有风格，不跨模块套用前端配置。
- JS、TS、JSX、TSX、Vue 文件格式化后，执行定向 ESLint 检查；样式文件按所属模块现有 Stylelint 配置执行定向检查。
- Java、XML、SQL、Shell、Python 等文件先确认所属模块是否已有格式化工具和配置；有则沿用，没有则遵循现有风格，不自行安装工具、增加插件或引入新的格式规范。
- 不格式化生成文件、构建产物或第三方代码，不执行全仓库格式化或带全量自动修复的 lint 命令。文件包含用户已有修改时，检查差异，避免无关格式变动。
- 只读分析、审查任务不执行格式化。完成后检查差异和 `git diff --check`，报告实际执行的检查；工具缺失、检查失败或未覆盖的文件类型应明确说明。
- 主前端在 `core/core-frontend` 目录使用 `./node_modules/.bin/prettier --write <本次修改的文件路径>`，随后对适用文件执行 `./node_modules/.bin/eslint <本次修改的 JS、TS、JSX、TSX、Vue 文件路径>`；占位符替换为明确的文件列表，不使用全目录通配符。

## 提交前定向检查

以下命令从仓库根目录运行，使用项目已安装的工具，不安装依赖、不构建：

```bash
# 未提交的本次前端改动（含暂存及非忽略新文件）
bash scripts/check-changed-frontend.sh

# 已提交的改动，指定修改前的准确提交 SHA
bash scripts/check-changed-frontend.sh --base <修改前提交SHA>

# 全量生产包前端 lint 入口，仅检查不构建
bash scripts/check-changed-frontend.sh --all

bash scripts/verify-standalone-source.sh
git diff --check
git diff --cached --check
```

定向脚本检查当前工作树相对基线的文件，包含暂存和非忽略的新文件，跳过删除文件及生成物。被 Git 忽略的新源码需先按明确任务路径纳入跟踪（例如 git add -N）。前端 src 内 JS/TS/Vue/JSX/TSX 使用 ESLint --no-ignore，包括历史忽略目录；Prettier 使用项目现有配置与忽略规则。已有历史错误应与本次新增错误区分，不得扩大忽略范围规避错误。配置或依赖清单变更另执行全量 lint；锁文件由现有锁文件检查负责。

定向检查发现同一前端文件的暂存与工作树内容不同，会直接失败，避免检查了未拟提交的版本；全量 lint 仍只检查工作树。不要为通过检查擅自丢弃用户改动。缺少工具或检查失败时非零退出；没有适用文件时报告 SKIP，不得将其写成 lint 通过。使用已有 prettier --write 修复明确文件后重新检查，禁止全仓库自动修复。远端完整构建、CI 和部署不在本 Fork 的源码交付范围内。

## 前端

以下命令在 `core/core-frontend` 执行，依赖需已安装：

| 命令 | 用途与边界 |
| --- | --- |
| `npm run lint:check` | 独立部署前端只读检查；包含常规源码及被历史忽略规则排除的首次改密组件 |
| `npm run ts:check` | TypeScript 检查；若存在基线问题，区分与本次改动的关系 |
| `./node_modules/.bin/eslint <改动文件路径>` | 定向 lint，不加 `--fix`；占位符需替换为实际文件 |
| `npm run dev` | 开发服务；当前配置端口 7070，代理后端 8100 |
| `npm run build:base` | base 模式构建 |
| `npm run build:distributed` | distributed 模式构建 |

- `npm run lint` 和 `npm run lint:stylelint` 带自动修复，不能作为只读检查命令；避免造成无关文件改动。
- `build:base` / `build:distributed` 会继续执行 `build:flush`，其中包含子目录依赖安装和文件生成。执行前确认副作用与任务范围一致。
- 前端没有统一 `test` 脚本。从 `core/core-frontend/tests/` 中查找对应场景的 README；饼图标签相关改动见 [饼图标签回归](../../core/core-frontend/tests/pie-label-overflow/README.md)。逻辑或组件夹具通过不等于完整产品回归。
- 浏览器问题按 [浏览器复现与回归](../../tests/browser/README.md) 使用独立 Playwright CLI 复现、Playwright Test 定向回归，不使用 Playwright MCP。该文档统一维护会话隔离、快照、报告和失败排查方式；CLI/Test 遇到限制时先排查工具配置和测试入口，只有用户明确要求时才调整工具约定。
- 不自动升级依赖或重建全部锁文件；新增依赖需说明必要性，并检查许可证、体积和实际跟踪的锁文件。
- 脚本与构建模式以 `package.json`、`vite.config.ts` 和对应配置为准；当前没有独立的 `build:lib` 脚本。

## 后端与整包

- 根目录 `mvn install` 用于当前聚合的 SDK 及父 POM；不会自动构建 `core` 和 XPack。
- 完整核心应用可在依赖就绪后使用 `mvn -f core/pom.xml package -Pstandalone` 或任务所需的其他 Profile；这会触发前端构建及资源处理，不能用作轻量或只读检查。
- 后端局部编译可使用 `mvn -f core/core-backend/pom.xml compile -Pstandalone`，前提是父 POM、SDK 和所需前端产物已就绪。Maven 生命周期可能复制资源、生成 Q 类和 flattened POM；它不是无副作用的语法检查。
- `standalone` 默认启用；`desktop` 使用桌面配置；`distributed` 需要相应依赖并排除替补权限代码。以实际 POM 为准，不使用未定义的 Profile。
- 前端 Maven 当前固定执行 `build:distributed`，不要认为后端 `-Pdesktop` 或 `-Pstandalone` 会自动切换前端模式。
- 后端 POM 当前 Surefire 的 `<skip>` 配置为 `false`；仍须核对所选 Profile 的有效 POM、命令行参数、实际日志和本次生成的测试报告，不得仅凭 `mvn test` 成功判断测试已执行。
- 行为测试需要启用时，先确认可行的项目测试入口；若需调整构建配置，保持改动明确且符合任务范围。无法执行时说明原因，不把编译结果写成测试通过。
- 不默认执行 `mvn clean`：前端 Maven clean 会清理依赖和锁文件，后端部分 Profile 会清理生成的静态资源。只在确实需要清理时使用。
- 不直接修改已有 SDK 二进制或生成类来绕过编译错误；修复源码及依赖关系后重新生成。

## 验证覆盖选择

| 改动类型 | 优先验证 |
| --- | --- |
| API / DTO | 请求与响应兼容性、前端调用、核心和扩展实现编译 |
| 权限 | 允许/拒绝、不同用户或组织、相关分享/嵌入路径、导出路径 |
| 查询 / 图表计算 | 空值、筛选、排序、聚合、行列权限及受影响的数据源方言 |
| JPA 更新 / 迁移 | 保留未提交字段、显式清空、事务失败、存量升级与失败重试 |
| 编辑器 / 图表 UI | 实际渲染、重复交互、保存重开、相关移动端或嵌入入口 |
| 部署 / Profile | 构建产物、资源位置、外置配置与目标运行模式 |

只声明实际验证过的环境和行为；未覆盖的数据库、入口或 Profile 明确列为限制。
