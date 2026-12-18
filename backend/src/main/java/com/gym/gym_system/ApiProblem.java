package com.gym.gym_system;

import static com.gym.gym_system.GymModels.ErrorBody;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;

class ApiProblem extends RuntimeException {
    final HttpStatus status;
    final String code;

    ApiProblem(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }
    static ApiProblem missing() { return new ApiProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "Record not found."); }
    static ApiProblem invalid(String message) { return new ApiProblem(HttpStatus.BAD_REQUEST, "INVALID_INPUT", message); }
    static ApiProblem conflict(String code, String message) { return new ApiProblem(HttpStatus.CONFLICT, code, message); }
    static ApiProblem auth() { return new ApiProblem(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Check the gym code, username and password."); }
}

@RestControllerAdvice
class ApiProblemAdvice {
    @ExceptionHandler(ApiProblem.class)
    ResponseEntity<ErrorBody> specific(ApiProblem e) {
        return ResponseEntity.status(e.status).body(new ErrorBody(e.getMessage(), e.code));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ErrorBody> invalidFields(MethodArgumentNotValidException e) {
        var field = e.getBindingResult().getFieldError();
        var message = field == null ? "Check your inputs." : "Check the value for " + field.getField() + ".";
        return specific(ApiProblem.invalid(message));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorBody> invalidJson() {
        return specific(ApiProblem.invalid("The request contains a missing or invalid value."));
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<ErrorBody> duplicate() {
        return specific(ApiProblem.conflict("CONFLICT", "This record conflicts with an existing record."));
    }
}
