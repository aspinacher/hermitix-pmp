package com.bb_docs.hermitix.orbit.defect;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/**
 * 关联附件（`POST .../defects/{id}/attachments`，需 `defect:manage`）。
 *
 * <p>文件先经**内核上传口** `POST /api/v1/me/uploads` 落库并返回 `{token, filename, contentType, size}`；
 * 再把 token 与元数据 POST 到这里建立与缺陷的关联——**同一份上传能力复用**，缺陷侧不重复实现上传。</p>
 */
public class DefectAttachAdd implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long defectId = ctx.pathId();

        if (ctx.db.one(ctx.sql("defect.common.defectExists"),
                Arrays.asList(defectId, projectId, workType)) == null) {
            return ctx.error(1004, "缺陷不存在");
        }

        Map<String, Object> body = ctx.request.body();
        String token = DefectSupport.text(body.get("token"));
        if (token == null) {
            return ctx.error(1001, "缺少上传 token（先调 POST /api/v1/me/uploads）");
        }
        String uploader = ctx.user == null ? null : DefectSupport.text(ctx.user.get("username"));
        long size = body.get("size") instanceof Number number ? number.longValue() : 0L;

        long id = ctx.db.insert(ctx.sql("defect.attachment.insert"), Arrays.asList(
                defectId, token, DefectSupport.text(body.get("filename")),
                DefectSupport.text(body.get("contentType")), size, uploader, ctx.now()));
        return ctx.ok(Map.of("id", id, "url", "/api/v1/public/files/" + token));
    }
}
