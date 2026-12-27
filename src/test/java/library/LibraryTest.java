package library;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LibraryTest {
    static final String CLEAN_CODE = "978-0-13-235088-4";
    static final String ALGORITHMS = "978-0-262-03384-8";

    /** A clock that a test can move forward. */
    static final class TestClock extends Clock {
        Instant now = Instant.parse("2026-01-10T08:00:00Z");

        void addDays(int days) {
            now = now.plus(days, ChronoUnit.DAYS);
        }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    @TempDir Path folder;
    TestClock clock = new TestClock();
    Library library;

    @BeforeEach
    void open() {
        library = new Library(folder.resolve("test.db").toString(), clock);
        library.addPerson("S1", "Demo Student", "CSE", Role.STUDENT, "password-1");
        library.addPerson("T1", "Demo Teacher", "CSE", Role.TEACHER, "password-2");
        library.addBook(CLEAN_CODE, "Clean Code", "Robert C. Martin", "Software", 2008, 1);
    }

    @AfterEach
    void close() {
        library.close();
    }

    static void refused(String part, Runnable action) {
        String message = assertThrows(LibraryException.class, action::run).getMessage();
        assertTrue(message.contains(part), message);
    }

    @Test
    void dataIsStillThereAfterARestart() {
        library.borrow("S1", CLEAN_CODE);
        library.rentLocker("S1", 7);
        library.close();
        library = new Library(folder.resolve("test.db").toString(), clock);
        assertEquals("Clean Code", library.loans("S1").getFirst().title());
        assertEquals("S1", library.lockersInUse().get(7));
        assertEquals(0, library.findBooks("clean").getFirst().available());
    }

    @Test
    void passwordsAreNotStored() throws Exception {
        assertEquals("Demo Student", library.login("S1", "password-1").name());
        refused("Wrong", () -> library.login("S1", "password-2"));
        refused("Wrong", () -> library.login("nobody", "password-1"));
        refused("at least", () -> library.addPerson("S2", "Short", "", Role.STUDENT, "1234567"));
        assertFalse(new String(Files.readAllBytes(folder.resolve("test.db")), "ISO-8859-1").contains("password-1"));
    }

    @Test
    void studentsGetTenDaysAndTeachersSixty() {
        assertEquals(LocalDate.of(2026, 1, 20), library.borrow("S1", CLEAN_CODE).due());
        library.giveBack("S1", library.loans("S1").getFirst().id());
        assertEquals(LocalDate.of(2026, 3, 11), library.borrow("T1", CLEAN_CODE).due());
    }

    @Test
    void theFineCountsOnlyDaysAfterTheDueDateAndCanBePaid() {
        library.borrow("S1", CLEAN_CODE);
        clock.addDays(10);
        assertEquals(0, library.totalFines("S1"));
        clock.addDays(3);
        assertEquals(75, library.totalFines("S1"));
        assertEquals(75, library.giveBack("S1", library.loans("S1").getFirst().id()));
        clock.addDays(30);
        assertEquals(75, library.totalFines("S1"));
        refused("from 1 to 75", () -> library.payFine("S1", 76));
        refused("from 1 to 75", () -> library.payFine("S1", -5));
        library.payFine("S1", 50);
        assertEquals(25, library.totalFines("S1"));
    }

    @Test
    void borrowingFollowsTheRules() {
        library.borrow("S1", CLEAN_CODE);
        refused("already have this", () -> library.borrow("S1", CLEAN_CODE));
        refused("All copies", () -> library.borrow("T1", CLEAN_CODE));
        refused("not in the library", () -> library.borrow("T1", ALGORITHMS));
        refused("do not have this", () -> library.giveBack("T1", library.loans("S1").getFirst().id()));
        refused("still has", () -> library.deleteBook(CLEAN_CODE));
        for (String isbn : List.of(ALGORITHMS, "9780134685991")) {
            library.addBook(isbn, "Book " + isbn, "Author", "Test", 2018, 1);
            library.borrow("S1", isbn);
        }
        library.addBook("9780201633610", "One too many", "Author", "Test", 1994, 1);
        refused("already have 3", () -> library.borrow("S1", "9780201633610"));
    }

    @Test
    void theLastCopyGoesToOnePerson() throws Exception {
        String file = folder.resolve("test.db").toString();
        Callable<Boolean> attempt1 = () -> tryToBorrow(file, "S1");
        Callable<Boolean> attempt2 = () -> tryToBorrow(file, "T1");
        try (var pool = Executors.newFixedThreadPool(2)) {
            int winners = 0;
            for (var result : pool.invokeAll(List.of(attempt1, attempt2))) {
                winners += result.get() ? 1 : 0;
            }
            assertEquals(1, winners);
        }
    }

    private boolean tryToBorrow(String file, String person) {
        try (Library other = new Library(file, clock)) {
            other.borrow(person, CLEAN_CODE);
            return true;
        } catch (LibraryException taken) {
            return false;
        }
    }

    @Test
    void searchTreatsSymbolsAsText() {
        assertEquals(1, library.findBooks("CLEAN").size());
        assertEquals(1, library.findBooks("978-0-13").size());
        assertEquals(1, library.findBooks("").size());
        assertEquals(0, library.findBooks("%").size());
        assertEquals(0, library.findBooks("' OR 1=1 --").size());
    }

    @Test
    void isbnIsChecked() {
        assertEquals("9780132350884", Isbn.parse(" 978-0-13-235088-4 "));
        refused("typing mistake", () -> Isbn.parse("978-0-13-235088-5"));
        refused("13 digits", () -> Isbn.parse("12345"));
        refused("at least one copy", () -> library.addBook(ALGORITHMS, "A", "B", "C", 2009, 0));
    }

    @Test
    void oneLockerForEachPerson() {
        library.rentLocker("S1", 3);
        refused("already have", () -> library.rentLocker("S1", 4));
        refused("taken", () -> library.rentLocker("T1", 3));
        refused("from 1 to 20", () -> library.rentLocker("T1", 21));
        library.releaseLocker("S1");
        library.rentLocker("T1", 3);
        refused("do not have", () -> library.releaseLocker("S1"));
    }
}
