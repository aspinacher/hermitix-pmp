package com.bb_docs.hermitix.orbit.defect;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

/**
 * 项目范围缺陷详情（`GET .../project-defects/{id}`，需 **`defect:view:project`**）：
 * 打开**别的工作类型**的缺陷也能看，供「当前项目」列表点进详情用（只读；编辑 / 流转仍在原工作类型下做）。
 */
public class DefectProjectDetail implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        return DefectDetail.load(ctx, true);
    }
}
