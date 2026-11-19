# framework/ — 宿主方向的「宿主增量」

> **背景**：本项目原先用四条 `framework/*` **Git 分支**承载四种宿主
> （netty / springboot / micronaut / quarkus）。2026-11 起改为**同一 `main` 树下的子目录**。
> **2026-11-18 起 springboot 宿主按统一技术风格规范 §1#4（Spring 全面禁用）移除**，
> 仅存 micronaut / quarkus 两条宿主增量。
> 不再需要 `rebuild_channel` 反复重建、也不再需要 `push-all` force-push 四条。

## 布局

| 子目录 | 宿主 | 内容 |
|---|---|---|
| （无 `netty/` 子目录） | 无宿主（**= 基线**） | 即 `src/` 本身，无增量（见下） |
| `micronaut/` | Micronaut 4.7.0 | `src/main/java/com/bb_docs/hermitix/boot/MicronautHermitixApplication.java` |
| `quarkus/` | Quarkus 3.15.1 | `src/main/java/com/bb_docs/hermitix/boot/QuarkusHermitixApplication.java` |

**每条宿主方向相对基线（`src/`）的全部差异** = 那一个入口类 + `pom.xml` 里的宿主段
（框架依赖 / BOM+netty 锁版 / shade Main-Class）。默认构建 = 基线本身（零宿主依赖）。

## 构建

`pom.xml` 有两个 Maven profile（`micronaut` / `quarkus`），各做三件事：
① 挂本子目录的 `src/` 为源码根（`build-helper:add-source`）；② 加宿主依赖（**含 netty 锁版**）；
③ 经 `${hermitix.mainClass}` 覆盖 shade 的 `Main-Class`。

- 默认：`hutil build package` → **纯 Netty**（= 基线）
- 宿主：`hutil build package -P <宿主>`（可重复 `-P`）
  - quarkus 另产出 `target/quarkus-app/quarkus-run.jar`（宿主 CDI 入口）

> ⚠ **quarkus profile 的一个坑（已在 pom 注释留痕）**：profile 的插件在 effective-pom 里
> 排在主 build 之后，`quarkus:build` 若按默认 `package` 会在 shade **之后**跑——此时 shade
> 已把 target jar 换成 uber-jar，增量化把「uber-jar + 各依赖」同时当输入 → smallrye-config
> 等 ServiceLoader 服务报「not a subtype」而崩。故 quarkus profile 把它绑到
> `prepare-package`（早于 shade）。

## 现状

两条宿主子目录只是**宿主增量**（一个入口类），构建时由 profile 叠加；基线即 `src/`。
原先的四条 `framework/*` **Git 分支已冻结**（内容已迁至此，不再同步演进）；分支删除待单独确认。
原先的四条 `framework/*` **Git 分支已冻结**（内容已迁至此，不再同步演进）；分支删除待单独确认。
