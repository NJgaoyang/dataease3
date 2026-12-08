# Element Plus 前端兼容性整改

当前使用 element-plus-secondary；保持已锁定版本，不改变 CSS 主题、登录及权限逻辑。

- 源码直接修复查询级联 Dialog、查询条件、筛选控件、流媒体配置、筛选器样式及表格阈值配置中的旧插槽/选项值。
- 公共 Vite 配置在 Vue 编译前进行 AST 级别兼容迁移，覆盖 PC、移动端及其他使用该配置的入口。仅处理应用 src 中的 Vue SFC，不修改第三方依赖，不屏蔽 console 警告，不在构建时写回源码。
- Dialog/Drawer 仅迁移直接 title 具名插槽；普通 title 属性、Collapse 等组件的 title 插槽保持原样。Radio/RadioButton 迁移未提供 value 的 label 选项；Checkbox/CheckboxButton 仅在静态可识别的 CheckboxGroup 内迁移 label 选项值，保留独立布尔 Checkbox 的显示标签；旧 true-label/false-label 改为 true-value/false-value。无默认插槽时保留 label 作为显示文字。
- 已存在新 API、混合 slot、动态 props、动态组件、渲染函数/JSX、跨组件提供的 CheckboxGroup、第三方库内部警告以及旧 text 按钮样式不能直接全局替换，需结合真实组件行为继续审查。未删除业务异常日志或粗暴隐藏警告。

## 本地检查

在 core/core-frontend 安装锁定依赖后运行：

```bash
node config/element-plus-compat.cjs
node --test tests/element-plus-compat/regression.cjs
```

第一条命令只扫描并报告；如需将所有确定的迁移落到源码，使用 `node config/element-plus-compat.cjs --write`，再检查 git diff、运行格式/回归测试。默认生产构建不需要此写回步骤，兼容迁移由公共 Vite 配置执行。

重新打包部署后，分别验证 PC 编辑器、移动端仪表板、筛选联动、级联、弹窗、单选/多选和浏览器 F12 控制台；真机及构建测试需要在用户环境验证。
