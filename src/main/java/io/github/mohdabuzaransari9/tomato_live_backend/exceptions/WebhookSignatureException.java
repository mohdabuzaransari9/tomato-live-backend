package io.github.mohdabuzaransari9.tomato_live_backend.exceptions;

public class WebhookSignatureException extends RuntimeException {

    public WebhookSignatureException(String message) {
        super(message);
    }
}
