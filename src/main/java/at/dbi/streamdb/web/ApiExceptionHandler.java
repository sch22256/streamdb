package at.dbi.streamdb.web;

import at.dbi.streamdb.bench.BenchmarkService.BusyException;
import com.mongodb.MongoWriteException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.Map;

/** Fehler als JSON {error: "..."} zurückgeben, damit das Frontend sie anzeigen kann. */
@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(BusyException.class)
    public ResponseEntity<Map<String, String>> busy(BusyException e) {
        return error(HttpStatus.CONFLICT, e.getMessage());
    }

    @ExceptionHandler(MongoWriteException.class)
    public ResponseEntity<Map<String, String>> mongoWrite(MongoWriteException e) {
        String msg = "MongoDB hat den Schreibzugriff abgelehnt (Code " + e.getError().getCode() + "): "
                + e.getError().getMessage();
        if (e.getError().getDetails() != null && !e.getError().getDetails().isEmpty()) {
            msg += "\n" + e.getError().getDetails().toJson();
        }
        return error(HttpStatus.BAD_REQUEST, msg);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<Map<String, String>> constraint(DataIntegrityViolationException e) {
        Throwable root = e.getMostSpecificCause();
        return error(HttpStatus.BAD_REQUEST, "PostgreSQL hat den Schreibzugriff abgelehnt: " + root.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> badRequest(IllegalArgumentException e) {
        return error(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<Map<String, String>> notFound(NoResourceFoundException e) {
        return error(HttpStatus.NOT_FOUND, e.getMessage());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, String>> other(Exception e) {
        log.error("Fehler in der API", e);
        return error(HttpStatus.INTERNAL_SERVER_ERROR, e.getClass().getSimpleName() + ": " + e.getMessage());
    }

    private static ResponseEntity<Map<String, String>> error(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Map.of("error", message == null ? status.getReasonPhrase() : message));
    }
}
