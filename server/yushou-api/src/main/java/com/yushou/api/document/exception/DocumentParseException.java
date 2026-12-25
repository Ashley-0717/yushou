package com.yushou.api.document.exception;

/**
 * 文档解析失败（格式损坏、加密、解析器异常等），由解析任务捕获并写入 document.parse_error。
 */
public class DocumentParseException extends RuntimeException {

    public DocumentParseException(String message) {
        super(message);
    }

    public DocumentParseException(String message, Throwable cause) {
        super(message, cause);
    }
}
