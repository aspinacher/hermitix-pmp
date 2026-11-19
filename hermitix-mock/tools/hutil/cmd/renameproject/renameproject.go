// Command renameproject 是 `hutil rename-project`：disguiser → hermitsim 全量重命名。
//
// 从 `tools/dev/rename_project.py` 迁来。**这是本仓库最有破坏性的工具**
// （它改遍整个工作区），故保留一个不可妥协的安全属性：
//
//	**--apply 才写盘；默认只报告、不动一个字节。**
//
// 这与 Python 版**刻意相反**（那边要显式给 --dry-run 才不写）。理由是：
// 改名这种一次性动作，误跑一次的代价是「整个工作区被批量替换、且多数改动
// 是你不想回的」；而多敲一个 --dry-run 的代价只是多跑一次。宁可贵，不可误。
//
// 其余三个设计要点照搬：
//  1. **映射表集中**（RULES）——改名规则只有一处；
//  2. **长 token 优先**：按长度降序替换，否则短 token 先吃掉长 token 的前缀；
//  3. **zip 例外**：`scripts/**/*.zip` 是二进制，但包内 *.groovy 引用了宿主类
//     包名，不解包改掉就会加载失败。
package renameproject
