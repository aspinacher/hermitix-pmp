package com.bb_docs.hermitix.orbit.defect;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

/**
 * 项目范围缺陷列表（`GET .../project-defects`，需 **`defect:view:project`**）：
 * **当前项目下全部工作类型**的缺陷（不分 work_type）。
 *
 * <p>查询逻辑与 {@link DefectList} 相同，只是忽略工作类型；权限在路由上卡（比 `defect:view` 更高），
 * 没这个权限点的用户在列表页看不到「当前项目」这个范围。</p>
 */
public class DefectProjectList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        return DefectList.query(ctx, true);
    }
}
