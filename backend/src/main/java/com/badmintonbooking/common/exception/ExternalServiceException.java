package com.badmintonbooking.common.exception;

/** Dịch vụ bên ngoài (payOS, Google...) không phản hồi được. Client có thể thử lại sau. Trả HTTP 503. */
public class ExternalServiceException extends RuntimeException {
    public ExternalServiceException(String message) {
        super(message);
    }
}
