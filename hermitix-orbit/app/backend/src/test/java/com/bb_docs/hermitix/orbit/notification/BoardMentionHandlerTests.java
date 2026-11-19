package com.bb_docs.hermitix.orbit.notification;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 待办 @提及通知的**成文**（`board.mention` → 站内消息文案）。
 *
 * <p>文案是最终到人眼里的东西，把「有卡片 key / 有标题 / 什么都没有」的组合钉住——载荷裁剪不能崩。</p>
 *
 * @author aspinacher
 * @since 2026-11-06
 */
class BoardMentionHandlerTests {

    @Test
    void readsAuthorCardKeyAndTitle() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("from", "alice");
        payload.put("key", "pay-31");
        payload.put("title", "修登录偶发失败");
        assertEquals("[待办] alice 在「pay-31」里 @ 了你：修登录偶发失败",
                BoardMentionHandler.compose(payload));
    }

    @Test
    void missingCardKeyStillProducesALine() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("from", "alice");
        assertEquals("[待办] alice 在卡片里 @ 了你", BoardMentionHandler.compose(payload));
    }

    @Test
    void barePayloadStillProducesALine() {
        assertEquals("[待办] 有人 在卡片里 @ 了你", BoardMentionHandler.compose(new LinkedHashMap<>()));
    }
}
