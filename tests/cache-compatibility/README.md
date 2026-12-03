# 独立部署缓存回归

本分支使用 Ehcache，不安装或启动 Redis。以下入口须在本地准备 JDK 21 和实际 Maven
依赖后执行，不属于远程 CI。

- `CACHE_DEPENDENCY_CP_FILE=/path/to/classpath.txt python3 tests/cache-compatibility/run.py`：
  原本地缓存读写、过期和默认时长回归。
- `CACHE_DEPENDENCY_CP_FILE=/path/to/classpath.txt CACHE_EHCACHE_JAKARTA_JAR=/path/to/ehcache-3.10.8-jakarta.jar python3 tests/cache-compatibility/run-integration.py`：
  产品 Ehcache XML、临时目录中的磁盘恢复和原有过期验证。

保留非 Redis 测试，不再编译已删除的 RedisCacheImpl 或 Redis 启动监听器。
历史版本的缓存升级对比仅限独立测试目录，不要求新项目迁移生产数据。
当前分支的结果须实际运行后记录；历史 Redis 测试结果不适用于此发行包。
