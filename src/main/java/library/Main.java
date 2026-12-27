package library;

import java.io.Console;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Scanner;

/** The menus. All rules are in {@link Library}. */
public final class Main {
    private final Library library;
    private final Scanner input = new Scanner(System.in);

    private Main(Library library) {
        this.library = library;
    }

    public static void main(String[] args) {
        try (Library library = new Library(args.length > 0 ? args[0] : "library.db", Clock.systemDefaultZone())) {
            new Main(library).run();
        } catch (NoSuchElementException endOfInput) {
            System.out.println();
        }
    }

    private void run() {
        System.out.println("VOID CENTURY LIBRARY");
        while (library.isNew()) {
            System.out.println("\nCreate the first admin account.");
            attempt(() -> library.addPerson(ask("ID"), ask("Name"), "", Role.ADMIN, askPassword("Password")));
        }
        while (choose("Log in", "Exit") == 1) {
            attempt(() -> {
                Person person = library.login(ask("ID"), askPassword("Password"));
                System.out.println("\nWelcome, " + person.name() + ".");
                if (person.role() == Role.ADMIN) {
                    adminMenu();
                } else {
                    borrowerMenu(person);
                }
            });
        }
    }

    private void adminMenu() {
        while (true) {
            int choice = choose("Books", "Add a book", "Delete a book", "People", "Add a person", "Fines", "Take a payment", "Lockers", "Log out");
            if (choice == 9) {
                return;
            }
            attempt(() -> {
                switch (choice) {
                    case 1 -> showBooks(library.findBooks(ask("Search (empty for all)")));
                    case 2 -> {
                        library.addBook(ask("ISBN"), ask("Title"), ask("Author"), ask("Category"), askNumber("Year"), askNumber("Copies"));
                        System.out.println("Added.");
                    }
                    case 3 -> {
                        library.deleteBook(ask("ISBN"));
                        System.out.println("Deleted.");
                    }
                    case 4 -> library.people().forEach(person -> System.out.printf("%-14s %-24s %-10s %s%n",
                        person.id(), person.name(), person.department(), person.role().name().toLowerCase()));
                    case 5 -> {
                        Role role = Role.values()[choose("Admin", "Student", "Teacher") - 1];
                        library.addPerson(ask("ID"), ask("Name"), ask("Department"), role, askPassword("Password"));
                        System.out.println("Added.");
                    }
                    case 6 -> library.people().stream().filter(person -> library.totalFines(person.id()) > 0)
                        .forEach(person -> System.out.printf("%-14s %-24s %d TK%n", person.id(), person.name(), library.totalFines(person.id())));
                    case 7 -> {
                        String id = ask("ID");
                        System.out.println("To pay now: " + library.unpaidFines(id) + " TK");
                        library.payFine(id, askNumber("Amount"));
                        System.out.println("Paid. Still open: " + library.unpaidFines(id) + " TK");
                    }
                    default -> showLockers();
                }
            });
        }
    }

    private void borrowerMenu(Person person) {
        while (true) {
            int choice = choose("Find a book", "Borrow a book", "Return a book", "My books and fines", "Rent a locker", "Release my locker", "Log out");
            if (choice == 7) {
                return;
            }
            attempt(() -> {
                switch (choice) {
                    case 1 -> showBooks(library.findBooks(ask("Search (empty for all)")));
                    case 2 -> System.out.println("Bring it back by " + library.borrow(person.id(), ask("ISBN")).due() + ".");
                    case 3 -> {
                        List<Loan> loans = library.loans(person.id());
                        if (loans.isEmpty()) {
                            throw new LibraryException("You have no books to return.");
                        }
                        int number = choose(loans.stream().map(loan -> loan.title() + ", due " + loan.due()).toArray(String[]::new));
                        int fine = library.giveBack(person.id(), loans.get(number - 1).id());
                        System.out.println(fine == 0 ? "Returned. Thank you." : "Returned late. Fine: " + fine + " TK");
                    }
                    case 4 -> {
                        library.loans(person.id()).forEach(loan -> System.out.println(loan.title() + ", due " + loan.due()));
                        System.out.println("Fines: " + library.totalFines(person.id()) + " TK");
                    }
                    case 5 -> {
                        showLockers();
                        library.rentLocker(person.id(), askNumber("Locker number"));
                        System.out.println("The locker is yours.");
                    }
                    default -> {
                        library.releaseLocker(person.id());
                        System.out.println("Released.");
                    }
                }
            });
        }
    }

    private static void showBooks(List<Book> books) {
        if (books.isEmpty()) {
            System.out.println("No books found.");
        }
        books.forEach(book -> System.out.printf("%s  %s, %s (%d). %d of %d available%n",
            book.isbn(), book.title(), book.author(), book.year(), book.available(), book.copies()));
    }

    private void showLockers() {
        Map<Integer, String> used = library.lockersInUse();
        for (int number = 1; number <= Library.LOCKERS; number++) {
            if (!used.containsKey(number)) {
                System.out.print(number + " ");
            }
        }
        System.out.println("are free.");
    }

    /** A broken rule is shown to the user, and the menu continues. */
    private static void attempt(Runnable action) {
        try {
            action.run();
        } catch (LibraryException error) {
            System.out.println(error.getMessage());
        }
    }

    private int choose(String... options) {
        System.out.println();
        for (int i = 0; i < options.length; i++) {
            System.out.println((i + 1) + ". " + options[i]);
        }
        while (true) {
            int choice = askNumber("Choose");
            if (choice >= 1 && choice <= options.length) {
                return choice;
            }
            System.out.println("Choose a number from 1 to " + options.length + ".");
        }
    }

    private String ask(String label) {
        System.out.print(label + ": ");
        return input.nextLine();
    }

    /** Hides the typing in a real terminal. */
    private String askPassword(String label) {
        Console console = System.console();
        if (console == null) {
            return ask(label);
        }
        char[] password = console.readPassword(label + ": ");
        return password == null ? "" : new String(password);
    }

    private int askNumber(String label) {
        while (true) {
            try {
                return Integer.parseInt(ask(label).strip());
            } catch (NumberFormatException error) {
                System.out.println("Enter a number.");
            }
        }
    }
}
