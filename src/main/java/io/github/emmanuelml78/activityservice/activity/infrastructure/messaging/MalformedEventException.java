package io.github.emmanuelml78.activityservice.activity.infrastructure.messaging;

/** A message that claims to be a known wallet event but cannot be read as one. */
class MalformedEventException extends RuntimeException {

    MalformedEventException(String message) {
        super(message);
    }

    MalformedEventException(String message, Throwable cause) {
        super(message, cause);
    }
}
