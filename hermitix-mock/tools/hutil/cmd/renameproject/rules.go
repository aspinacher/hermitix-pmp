package renameproject

// buildRules 按 Spec 生成映射表。**派生规则只在 names.go 一处定义**，这里只负责
// 把它们铺成 (旧, 新) 对——下次改名改 names.go 的派生，不用动本文件。
//
// 表的**应用顺序**是「按旧串长度降序」（applyRules 里排），故书写次序无关；
// 但刻意按「最具体 → 最宽泛」排列，便于人读。
//
// ## 为什么需要「比短形更具体」的几条
//
// 光有 裸短形 一条规则会错三处，故各自补更具体的规则挡在前面：
//  1. **工件名**：`<artifactId>hermitsim</artifactId>` 若只按短形替换会变成
//     `<artifactId>hermitix</artifactId>`——丢了全称 hermitix-mock；
//  2. **jar 名**：`hermitsim-1.0.0.jar` 同理（还要覆盖文档里的 `hermitsim-<版本>.jar`
//     占位形式，那条更长、同样排在前）；
//  3. **类名**：`HermitsimApplication` 必须先于 `Hermitsim` 命中，否则短形先吃掉
//     前缀，留下 `HermitixApplication` 之外的拼接错位（本仓实测过的形态）；
//  4. **环境变量**：`HERMITSIM_` 与 `hermitsim` **大小写不同**，大小写敏感替换下
//     互不命中，必须单列一条。
func buildRules(s Spec) [][2]string {
	if s.OldSlug == "" || s.NewName == "" {
		return nil // 规范未装载：不产规则（空旧串会炸全文，见 applyRulesTo）
	}
	return [][2]string{
		// Maven 工件名（全称）
		{"<artifactId>" + s.OldSlug + "</artifactId>",
			"<artifactId>" + s.NewName + "</artifactId>"},
		// jar 名：文档占位形 + 真实版本形（都排在裸短形前面）
		{s.OldSlug + "-<版本>.jar", s.NewName + "-<版本>.jar"},
		{s.OldSlug + "-" + s.Version + ".jar", s.NewName + "-" + s.Version + ".jar"},
		// 包名 / 模块路径
		{s.OldPkg, s.NewPkg},
		// 类名（含宿主子类 SpringBootHermitsimApplication 等——子串命中即可）
		{s.OldCamel + "Application", s.NewCamel + "Application"},
		{s.OldCamel, s.NewCamel},
		// 环境变量（全大写）
		{s.OldEnv, s.NewEnv},
		// 裸短形（路径 / 配置前缀 / 展示名的最后兜底）
		{s.OldSlug, s.NewSlug},
	}
}
