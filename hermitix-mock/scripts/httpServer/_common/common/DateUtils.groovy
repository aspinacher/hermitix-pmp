// 全局公共工具：时间格式化（_common.zip 共享，所有交易组可直接 import）
package common

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

class DateUtils {

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    /** 当前时间，格式 yyyy-MM-dd HH:mm:ss。 */
    static String now() {
        return LocalDateTime.now().format(FMT)
    }
}
