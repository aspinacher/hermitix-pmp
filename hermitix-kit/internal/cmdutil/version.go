package cmdutil

// Version 发布版本号:源码里是 dev 占位,发布时由 scripts/release.ps1 经
// -ldflags "-X hermitix-kit/internal/cmdutil.Version=vX.Y.Z" 注入(P2 工作令
// P2-kit 第 3 条:版本号经 -ldflags 注入,单文件分发)。
var Version = "0.1.0-dev"
