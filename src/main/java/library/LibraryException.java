package library;

/** A rule was broken. The message is written for the person at the keyboard. */
public class LibraryException extends RuntimeException {
    public LibraryException(String message) {
        super(message);
    }
}
