package tasks

// Deprecated（S-310 / 43 册）：插件 = jar 拆分的构建产物，无热加载增量发布。
// deploy_plugins 已删除——插件变更一律走完整 deploy（构建 → 打包 → compose 重建 → 进程重启）。
func deployPluginsRemoved() {}
