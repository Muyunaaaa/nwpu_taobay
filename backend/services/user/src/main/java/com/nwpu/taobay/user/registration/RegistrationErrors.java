package com.nwpu.taobay.user.registration;

import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice(assignableTypes = {RegistrationController.class, com.nwpu.taobay.user.profile.MemberProfileController.class})
public class RegistrationErrors {
    @ExceptionHandler(ResponseStatusException.class)
    public ProblemDetail report(ResponseStatusException failure) {
        return ProblemDetail.forStatusAndDetail(failure.getStatusCode(),
                failure.getReason() == null ? "Request rejected" : failure.getReason());
    }
}
