package com.nwpu.taobay.auth.registration;

import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice(assignableTypes = {RegistrationCodeController.class, com.nwpu.taobay.auth.login.LoginController.class,
        com.nwpu.taobay.auth.login.SessionInspectionController.class})
public class RegistrationErrors {
    @ExceptionHandler(ResponseStatusException.class)
    public ProblemDetail report(ResponseStatusException failure) {
        return ProblemDetail.forStatusAndDetail(failure.getStatusCode(),
                failure.getReason() == null ? "Request rejected" : failure.getReason());
    }
}
