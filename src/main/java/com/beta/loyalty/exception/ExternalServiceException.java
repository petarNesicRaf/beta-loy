package com.beta.loyalty.exception;

// A third-party service we depend on (e.g. the Tax Administration's receipt verification) is
// down or answered garbage - not the caller's fault, so 502 and "try again", never a 500.
public class ExternalServiceException extends RuntimeException {
    public ExternalServiceException(String message) {
        super(message);
    }
}
