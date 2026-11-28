package com.bb_docs.hermitix.orbit.defect;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 用例 / 需求转缺陷。来源表只读；缺陷、来源关联和附件在同一事务写入。
 *
 * <p>请求体复用普通新建字段，缺省 title / description 从来源预填。attachments 支持上传 token
 * 字符串数组，也兼容既有 {token, filename, contentType, size} 对象项。</p>
 */
public class DefectConvert implements ApiHandler {

    private record Attachment(String token, String filename, String contentType, long size) {
    }

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long sourceId = ctx.pathId();
        String path = ctx.request.path == null ? "" : ctx.request.path;
        boolean fromCase = path.contains("/cases/");
        boolean fromRequirement = path.contains("/requirements/");
        if (fromCase == fromRequirement) {
            return ctx.error(1001, "转缺陷来源只能是用例或需求");
        }

        String refType = fromCase ? "CASE" : "REQUIREMENT";
        String sourceSql = fromCase ? "defect.convert.caseSource" : "defect.convert.requirementSource";
        List<Object> sourceParams = fromCase
                ? Arrays.asList(sourceId, projectId, workType)
                : Arrays.asList(sourceId, projectId);
        Map<String, Object> source = ctx.db.one(ctx.sql(sourceSql), sourceParams);
        if (source == null) {
            return ctx.error(1004, fromCase ? "来源用例不存在" : "来源需求不存在");
        }

        Map<String, Object> body = new LinkedHashMap<>(ctx.request.body());
        if (DefectSupport.text(body.get("title")) == null
                || body.get("title").toString().trim().isEmpty()) {
            body.put("title", source.get("title"));
        }
        if (DefectSupport.text(body.get("description")) == null) {
            body.put("description", source.get("description"));
        }

        Object attachments = attachments(ctx, body.get("attachments"));
        if (attachments instanceof Map<?, ?> error) {
            return error;
        }
        @SuppressWarnings("unchecked")
        List<Attachment> pending = (List<Attachment>) attachments;
        String uploader = ctx.user == null ? null : DefectSupport.text(ctx.user.get("username"));

        return ctx.db.tx(() -> {
            Object created = DefectCreate.create(ctx, body);
            Long defectId = createdId(created);
            if (defectId == null) {
                return created;
            }
            ctx.db.insert(ctx.sql("defect.link.insert"), Arrays.asList(defectId, refType, sourceId));
            for (Attachment attachment : pending) {
                ctx.db.insert(ctx.sql("defect.attachment.insert"), Arrays.asList(
                        defectId, attachment.token(), attachment.filename(), attachment.contentType(),
                        attachment.size(), uploader, ctx.now()));
            }
            return created;
        });
    }

    /** 解析附件；字符串 token 必须从真实上传记录取元数据。 */
    private static Object attachments(ScriptContext ctx, Object raw) {
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof List<?> items)) {
            return ctx.error(1001, "attachments 必须是数组");
        }
        List<Attachment> result = new ArrayList<>();
        for (Object item : items) {
            if (item instanceof String tokenText) {
                String token = DefectSupport.text(tokenText);
                Map<String, Object> upload = token == null ? null
                        : ctx.db.one(ctx.sql("defect.convert.attachmentSource"), List.of(token));
                if (upload == null) {
                    return ctx.error(1004, "附件上传记录不存在");
                }
                result.add(new Attachment(token, DefectSupport.text(upload.get("filename")),
                        DefectSupport.text(upload.get("contentType")), size(upload.get("size"))));
            } else if (item instanceof Map<?, ?> map) {
                String token = DefectSupport.text(map.get("token"));
                if (token == null) {
                    return ctx.error(1001, "附件缺少上传 token");
                }
                result.add(new Attachment(token, DefectSupport.text(map.get("filename")),
                        DefectSupport.text(map.get("contentType")), size(map.get("size"))));
            } else {
                return ctx.error(1001, "attachments 项必须是上传 token 或附件对象");
            }
        }
        return result;
    }

    private static long size(Object value) {
        return value instanceof Number number ? number.longValue() : 0L;
    }

    /** 创建校验失败时没有缺陷 id，原样返回业务信封。 */
    @SuppressWarnings("unchecked")
    private static Long createdId(Object created) {
        if (!(created instanceof Map<?, ?> envelope) || !(envelope.get("data") instanceof Map<?, ?> data)) {
            return null;
        }
        Object id = data.get("id");
        return id instanceof Number number ? number.longValue() : null;
    }
}
