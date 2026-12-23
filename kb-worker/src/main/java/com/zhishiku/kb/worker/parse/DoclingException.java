package com.zhishiku.kb.worker.parse;

/**
 * Docling 调用失败的受控异常，不携带供应商完整响应正文。
 */
public final class DoclingException extends RuntimeException {

    private final Integer status;
    private final String code;
    private final boolean retryable;

    public DoclingException(String code, String message, Integer status, boolean retryable) {
        super(message);
        this.status = status;
        this.code = code;
        this.retryable = retryable;
    }

    public Integer status() {
        return status;
    }

    public String code() {
        return code;
    }

    public boolean retryable() {
        return retryable;
    }
}
