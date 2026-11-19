package com.bb_docs.hermitix.seed.service;

/**
 * 一条校验问题（见 docs/09 §3）：级别 + 错误码 + 中文可定位说明。
 */
public record Issue(Level level, String code, String message) {

    public enum Level {
        ERROR, WARN
    }

    public static Issue error(String code, String message) {
        return new Issue(Level.ERROR, code, message);
    }

    public static Issue warn(String code, String message) {
        return new Issue(Level.WARN, code, message);
    }

    public boolean isError() {
        return level == Level.ERROR;
    }

    @Override
    public String toString() {
        return "[" + (isError() ? "错误" : "警告") + "] " + code + " " + message;
    }
}
