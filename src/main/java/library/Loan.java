package library;

import java.time.LocalDate;

public record Loan(long id, String personId, String isbn, String title, LocalDate borrowed, LocalDate due) {}
