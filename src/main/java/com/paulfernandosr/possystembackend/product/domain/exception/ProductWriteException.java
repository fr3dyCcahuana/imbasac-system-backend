package com.paulfernandosr.possystembackend.product.domain.exception;

import lombok.Getter;

@Getter
public class ProductWriteException extends RuntimeException {
    private final int status;
    private final String code;

    public ProductWriteException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }
}
