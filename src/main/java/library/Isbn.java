package library;

public final class Isbn {
    private Isbn() {}

    /** Returns the 13 digits without hyphens, after checking the last digit. */
    public static String parse(String text) {
        String digits = text.replaceAll("[\\s-]", "");
        if (!digits.matches("97[89]\\d{10}")) {
            throw new LibraryException("An ISBN has 13 digits and starts with 978 or 979.");
        }
        int sum = 0;
        for (int i = 0; i < 12; i++) {
            sum += (digits.charAt(i) - '0') * (i % 2 == 0 ? 1 : 3);
        }
        if ((10 - sum % 10) % 10 != digits.charAt(12) - '0') {
            throw new LibraryException("This ISBN has a typing mistake: the last digit does not fit.");
        }
        return digits;
    }
}
