---
name: go-mod-vendor-prunes-subsets
description: go mod vendor 只保留用到的符号，所以"某能力在依赖树里"不等于"在 vendor 里"——判断可行性必须看 vendor 而非模块缓存
metadata:
  type: feedback
---

判断"能不能不引新依赖做到 X"，**必须看 `vendor/`，不能看模块缓存或 `go list -m all`**。
`go mod vendor` 会按实际引用把每个 module 剪成子集：包里有的函数，
vendor 里未必有。前者给你"零成本"的错觉，后者才是编译期真正看到的东西。

**Why:** 2026-11-10 做 hermitix-load 的托盘外壳（`hermitix-load gui --tray`）时踩到：
先断言"`golang.org/x/sys/windows` 已在依赖树里，所以 Win32 托盘零新依赖"，
依据是模块缓存里能 `LoadLibrary("user32.dll")` + `GetProcAddress(CreateWindowExW)` 成功。
开始写才发现 vendor 里只有 `EnumWindows`/`ShellExecute` 一类，
`RegisterClassEx`/`CreateWindowEx`/`GetMessage`/`Shell_NotifyIconW` **一个都没有**。
结论（不引新 module）侥幸仍成立，因为 `NewLazyDLL`/`NewProc`/`NewCallback`
三个原語 vendor 里还在；但那是运气，不是当初的推理。

**How to apply:** 说"零依赖可行"之前，
`ls vendor/<module>/` 并 grep 具体符号；没有包装函数但原语在，
就自己声明 proc（Win32 这类固定 ABI 声明一次不会变），
并为结构体偏移写测试钉死。同理适用于任何"已有依赖应该够用"的判断。
相关：[[verify-behavior-not-return-values]]、[[dependency-cost-vs-capability]]。
