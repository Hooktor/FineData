package dev.finedata.web;

import jakarta.validation.ConstraintViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
class HttpErrors extends ResponseEntityExceptionHandler {
    @ExceptionHandler(ApiFailure.class)
    ProblemDetail application(ApiFailure error) {
        return error.problem();
    }

    @ExceptionHandler(ConstraintViolationException.class)
    ProblemDetail invalid() {
        return new ApiFailure(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "Paramètres hors limites.").problem();
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    ProblemDetail conflict() {
        return new ApiFailure(HttpStatus.CONFLICT, "SOURCE_CHANGED", "La source a été modifiée. Rechargez-la et réessayez.").problem();
    }

    @ExceptionHandler(Exception.class)
    ProblemDetail other(Exception error) {
        var incident = java.util.UUID.randomUUID().toString();
        logger.error("Incident " + incident + " (" + error.getClass().getSimpleName() + ")");
        var problem = new ApiFailure(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Une erreur interne est survenue.").problem();
        problem.setProperty("trace_id", incident);
        return problem;
    }
}
