package com.bb_docs.hermitix.orbit.defect;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/**
 * 删除附件（`DELETE .../defects/{id}/attachments/{attachmentId}`，需 `defect:manage`）。
 *
 * <p>只删**关联行**；文件本体留在对象存储 / 磁盘（无引用后可由运维侧按需清理）。</p>
 */
public class DefectAttachRemove implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long defectId = ctx.pathId();

        if (ctx.db.one(ctx.sql("defect.common.defectExists"),
                Arrays.asList(defectId, projectId, workType)) == null) {
            return ctx.error(1004, "缺陷不存在");
        }

        long attachmentId = ctx.pathId("attachmentId");
        ctx.db.execute(ctx.sql("defect.attachment.delete"), Arrays.asList(attachmentId, defectId));
        return ctx.ok(Map.of("deleted", true));
    }
}
