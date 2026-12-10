# 前端构建质量专项整改

## 本轮处理

- 删除三种语言 role.custom_role 重复定义，保留原翻译。
- 颜色转换采用十六进制数值解析；告警消息采用固定模板函数、转义动态文本，不执行字符串代码。
- 素材及静态图片保留异步请求边界和原认证 API；Axios 权限轮询/菜单复用已经初始化的同一认证客户端，避免直接反向导入 service。保留身份、版本校验与拦截器。
- CanvasCore 已被其他入口静态引入的图表放大/操作栏/弹出区域组件统一导入；放大组件仍在使用时挂载。收窄自定义组件注册的动态路径；G2 子弹图复用已有 Chart 导入。上述措施不保证实际包体积下降。
- 不修改第三方依赖版本，不提高 chunkSizeWarningLimit，不屏蔽构建 WARN。保留默认 Rollup 分包策略，基于实际模块图再确定拆包方式。

## 本地检查

在 core/core-frontend 安装锁定依赖后：

```bash
node config/build-quality.cjs
node --test tests/build-quality/regression.cjs tests/policy-runtime/regression.cjs
DATAEASE_BUILD_REPORT=1 npm run build:base
```

源码扫描报告静态对象重复键、直接 eval/Function 构造、常见全局调用、debug/log 和解析异常，不自动删除日志。可用 --strict 使重复键/动态执行/解析异常返回非零；间接调用、动态模板表达式、第三方代码及运行时语义仍需人工审查。

可选构建报告 .build-quality-report.json 位于前端目录（不进入发行资源），包含实际 Rollup 静态循环组、混合导入及各入口 JS 静态依赖字节数与 gzip 估算，延迟依赖单列，不等同于真实浏览器网络/性能结果。按 index/mobile/panel 比较，避免未测量便强制拆包。需本地构建、浏览器验证权限轮询、刷新、图表放大、弹出区域、素材图片、告警编辑和手机端首屏。
