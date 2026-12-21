package lab.erp.contract.web;

import java.util.Map;

/** Becomes a 422 problem+json; the map is field to message. */
public class FieldErrorsException extends RuntimeException {
    private final transient Map<String, String> errors;

    public FieldErrorsException(Map<String, String> errors) {
        super("Invalid request");
        this.errors = errors;
    }

    Map<String, String> errors() {
        return errors;
    }
}
