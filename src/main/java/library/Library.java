package library;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/** All rules of the library. It never reads the keyboard or prints. */
public final class Library implements AutoCloseable {
    public static final int MAX_LOANS = 3;
    public static final int FINE_PER_DAY = 25;
    public static final int LOCKERS = 20;
    public static final int MIN_PASSWORD = 8;

    private static final String[] SCHEMA = {
        """
        CREATE TABLE IF NOT EXISTS people (
            id TEXT PRIMARY KEY, name TEXT NOT NULL, department TEXT NOT NULL,
            role TEXT NOT NULL, password TEXT NOT NULL, fines INTEGER NOT NULL DEFAULT 0 CHECK (fines >= 0))""",
        """
        CREATE TABLE IF NOT EXISTS books (
            isbn TEXT PRIMARY KEY, title TEXT NOT NULL, author TEXT NOT NULL,
            category TEXT NOT NULL, year INTEGER NOT NULL, copies INTEGER NOT NULL CHECK (copies > 0))""",
        """
        CREATE TABLE IF NOT EXISTS loans (
            id INTEGER PRIMARY KEY, person_id TEXT NOT NULL REFERENCES people(id),
            isbn TEXT NOT NULL, title TEXT NOT NULL, borrowed TEXT NOT NULL, due TEXT NOT NULL, returned TEXT)""",
        """
        CREATE UNIQUE INDEX IF NOT EXISTS one_open_loan ON loans(person_id, isbn) WHERE returned IS NULL""",
        """
        CREATE TABLE IF NOT EXISTS lockers (
            number INTEGER PRIMARY KEY, person_id TEXT NOT NULL UNIQUE REFERENCES people(id))""",
    };

    private static final String BOOKS = """
        SELECT b.*, b.copies - (SELECT count(*) FROM loans l WHERE l.isbn = b.isbn AND l.returned IS NULL) AS available
        FROM books b""";

    private final Connection db;
    private final Clock clock;

    public Library(String file, Clock clock) {
        this.clock = clock;
        try {
            db = DriverManager.getConnection("jdbc:sqlite:" + file);
            try (Statement statement = db.createStatement()) {
                statement.execute("PRAGMA foreign_keys = ON");
                statement.execute("PRAGMA busy_timeout = 5000");
                for (String table : SCHEMA) {
                    statement.execute(table);
                }
            }
        } catch (SQLException error) {
            throw new IllegalStateException("The database could not be opened: " + error.getMessage(), error);
        }
    }

    // People

    public boolean isNew() {
        return query("SELECT 1 FROM people WHERE role = 'ADMIN'", row -> true).isEmpty();
    }

    public void addPerson(String id, String name, String department, Role role, String password) {
        String cleanId = required(id, "ID");
        if (password.length() < MIN_PASSWORD) {
            throw new LibraryException("Use a password with at least " + MIN_PASSWORD + " characters.");
        }
        if (person(cleanId).isPresent()) {
            throw new LibraryException("Somebody already has this ID.");
        }
        update("INSERT INTO people (id, name, department, role, password) VALUES (?, ?, ?, ?, ?)",
            cleanId, required(name, "Name"), department.strip(), role.name(), Passwords.hash(password));
    }

    public Person login(String id, String password) {
        List<String> stored = query("SELECT password FROM people WHERE id = ?", row -> row.getString(1), id.strip());
        if (stored.isEmpty() || !Passwords.matches(password, stored.getFirst())) {
            throw new LibraryException("Wrong ID or password.");
        }
        return person(id.strip()).orElseThrow();
    }

    public Optional<Person> person(String id) {
        return query("SELECT * FROM people WHERE id = ?", Library::toPerson, id).stream().findFirst();
    }

    public List<Person> people() {
        return query("SELECT * FROM people ORDER BY role, name", Library::toPerson);
    }

    // Books

    public void addBook(String isbn, String title, String author, String category, int year, int copies) {
        String digits = Isbn.parse(isbn);
        if (copies < 1) {
            throw new LibraryException("Add at least one copy.");
        }
        if (year < 1000 || year > LocalDate.now(clock).getYear() + 1) {
            throw new LibraryException("Check the year.");
        }
        if (book(digits).isPresent()) {
            throw new LibraryException("This book is already in the library.");
        }
        update("INSERT INTO books VALUES (?, ?, ?, ?, ?, ?)",
            digits, required(title, "Title"), required(author, "Author"), category.strip(), year, copies);
    }

    public void deleteBook(String isbn) {
        Book book = bookOrFail(isbn);
        if (book.available() < book.copies()) {
            throw new LibraryException("Somebody still has a copy of this book.");
        }
        update("DELETE FROM books WHERE isbn = ?", book.isbn());
    }

    /** Finds books by a part of the title, author, category or ISBN. An empty text finds all. */
    public List<Book> findBooks(String text) {
        String term = "%" + text.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        String digits = term.replace("-", "");
        return query(BOOKS + " WHERE title LIKE ? ESCAPE '\\' OR author LIKE ? ESCAPE '\\'"
            + " OR category LIKE ? ESCAPE '\\' OR isbn LIKE ? ESCAPE '\\' ORDER BY title", Library::toBook, term, term, term, digits);
    }

    // Loans and fines

    public Loan borrow(String personId, String isbn) {
        return transaction(() -> {
            Person person = person(personId).orElseThrow(() -> new LibraryException("This person does not exist."));
            if (person.role() == Role.ADMIN) {
                throw new LibraryException("Admins do not borrow books.");
            }
            Book book = bookOrFail(isbn);
            List<Loan> open = loans(personId);
            if (open.stream().anyMatch(loan -> loan.isbn().equals(book.isbn()))) {
                throw new LibraryException("You already have this book.");
            }
            if (open.size() >= MAX_LOANS) {
                throw new LibraryException("You already have " + MAX_LOANS + " books. Return one first.");
            }
            if (book.available() < 1) {
                throw new LibraryException("All copies are out.");
            }
            LocalDate today = LocalDate.now(clock);
            update("INSERT INTO loans (person_id, isbn, title, borrowed, due) VALUES (?, ?, ?, ?, ?)",
                personId, book.isbn(), book.title(), today, today.plusDays(person.role().loanDays));
            return loans(personId).getLast();
        });
    }

    /** Returns the fine for this book in taka. */
    public int giveBack(String personId, long loanId) {
        return transaction(() -> {
            Loan loan = loans(personId).stream().filter(item -> item.id() == loanId).findFirst()
                .orElseThrow(() -> new LibraryException("You do not have this book."));
            int fine = fineSoFar(loan);
            update("UPDATE loans SET returned = ? WHERE id = ?", LocalDate.now(clock), loan.id());
            update("UPDATE people SET fines = fines + ? WHERE id = ?", fine, personId);
            return fine;
        });
    }

    /** Books this person still has, oldest first. */
    public List<Loan> loans(String personId) {
        return query("SELECT * FROM loans WHERE person_id = ? AND returned IS NULL ORDER BY id", Library::toLoan, personId);
    }

    public int fineSoFar(Loan loan) {
        return (int) Math.max(0, ChronoUnit.DAYS.between(loan.due(), LocalDate.now(clock))) * FINE_PER_DAY;
    }

    /** Fines of books already returned. This is what can be paid now. */
    public int unpaidFines(String personId) {
        return query("SELECT fines FROM people WHERE id = ?", row -> row.getInt(1), personId).stream().findFirst().orElse(0);
    }

    public int totalFines(String personId) {
        return unpaidFines(personId) + loans(personId).stream().mapToInt(this::fineSoFar).sum();
    }

    public void payFine(String personId, int amount) {
        int unpaid = unpaidFines(personId);
        if (amount < 1 || amount > unpaid) {
            throw new LibraryException("Enter an amount from 1 to " + unpaid + " TK.");
        }
        update("UPDATE people SET fines = fines - ? WHERE id = ?", amount, personId);
    }

    // Lockers

    /** Locker number and person, for lockers in use. */
    public Map<Integer, String> lockersInUse() {
        Map<Integer, String> used = new TreeMap<>();
        query("SELECT * FROM lockers", row -> used.put(row.getInt("number"), row.getString("person_id")));
        return used;
    }

    public void rentLocker(String personId, int number) {
        if (number < 1 || number > LOCKERS) {
            throw new LibraryException("Choose a locker from 1 to " + LOCKERS + ".");
        }
        Map<Integer, String> used = lockersInUse();
        if (used.containsValue(personId)) {
            throw new LibraryException("You already have a locker.");
        }
        if (used.containsKey(number)) {
            throw new LibraryException("This locker is taken.");
        }
        update("INSERT INTO lockers VALUES (?, ?)", number, personId);
    }

    public void releaseLocker(String personId) {
        if (update("DELETE FROM lockers WHERE person_id = ?", personId) == 0) {
            throw new LibraryException("You do not have a locker.");
        }
    }

    @Override
    public void close() {
        try {
            db.close();
        } catch (SQLException error) {
            throw new IllegalStateException(error);
        }
    }

    // Helpers

    private Optional<Book> book(String digits) {
        return query(BOOKS + " WHERE b.isbn = ?", Library::toBook, digits).stream().findFirst();
    }

    private Book bookOrFail(String isbn) {
        return book(Isbn.parse(isbn)).orElseThrow(() -> new LibraryException("This book is not in the library."));
    }

    private static String required(String text, String label) {
        if (text.isBlank()) {
            throw new LibraryException(label + " is missing.");
        }
        return text.strip();
    }

    private static Person toPerson(ResultSet row) throws SQLException {
        return new Person(row.getString("id"), row.getString("name"), row.getString("department"), Role.valueOf(row.getString("role")));
    }

    private static Book toBook(ResultSet row) throws SQLException {
        return new Book(row.getString("isbn"), row.getString("title"), row.getString("author"), row.getString("category"),
            row.getInt("year"), row.getInt("copies"), row.getInt("available"));
    }

    private static Loan toLoan(ResultSet row) throws SQLException {
        return new Loan(row.getLong("id"), row.getString("person_id"), row.getString("isbn"), row.getString("title"),
            LocalDate.parse(row.getString("borrowed")), LocalDate.parse(row.getString("due")));
    }

    private interface Reader<T> {
        T read(ResultSet row) throws SQLException;
    }

    private interface Work<T> {
        T run();
    }

    private PreparedStatement prepare(String sql, Object... values) throws SQLException {
        PreparedStatement statement = db.prepareStatement(sql);
        for (int i = 0; i < values.length; i++) {
            statement.setObject(i + 1, values[i] instanceof LocalDate date ? date.toString() : values[i]);
        }
        return statement;
    }

    private <T> List<T> query(String sql, Reader<T> reader, Object... values) {
        try (PreparedStatement statement = prepare(sql, values); ResultSet rows = statement.executeQuery()) {
            List<T> result = new ArrayList<>();
            while (rows.next()) {
                result.add(reader.read(rows));
            }
            return result;
        } catch (SQLException error) {
            throw new IllegalStateException(error);
        }
    }

    private int update(String sql, Object... values) {
        try (PreparedStatement statement = prepare(sql, values)) {
            return statement.executeUpdate();
        } catch (SQLException error) {
            throw new IllegalStateException(error);
        }
    }

    /** Takes the write lock first, so two running programs cannot lend the same last copy. */
    private <T> T transaction(Work<T> work) {
        update("BEGIN IMMEDIATE");
        try {
            T result = work.run();
            update("COMMIT");
            return result;
        } catch (RuntimeException error) {
            update("ROLLBACK");
            throw error;
        }
    }
}
