package app.studybuddy.ai;

public class TransientModelException extends RuntimeException {

    public TransientModelException(String message, Throwable cause) {
        super(message, cause);
    }
}
