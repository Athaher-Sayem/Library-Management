# Library Management

A library for the terminal, in Java. Students and teachers borrow books, admins run the shelves, and everything is saved in SQLite.

[![CI](https://github.com/Athaher-Sayem/Library-Management/actions/workflows/ci.yml/badge.svg)](https://github.com/Athaher-Sayem/Library-Management/actions/workflows/ci.yml)

## How it fits together

```mermaid
flowchart TD
    U[Student, teacher or admin] --> M[Main.java: menus]
    M --> L[Library.java: every rule]
    L --> B{Copy free and under 3 books?}
    B -->|yes| O[Loan: 10 or 60 days]
    B -->|no| X[Refused]
    O --> R[Return]
    R -->|late| F[Fine: 25 TK a day]
    L --> D[(SQLite)]
    T[Tests with a movable clock] --> L
```

## Run it

Needs Java 21 and Maven.

```bash
mvn package
java -jar target/library.jar
```

The first start asks you to create an admin. Data is kept in `library.db` in the current folder.

## Rules

| | Student | Teacher |
|---|---|---|
| Loan time | 10 days | 60 days |
| Books at once | 3 | 3 |
| Late fine | 25 TK a day | 25 TK a day |

- A person can have one copy of a book, and one of the 20 lockers.
- A book cannot be deleted while somebody has a copy.
- The ISBN is checked with its last digit, so typing mistakes are found.
- Passwords are stored as salted hashes (PBKDF2).

## How it is built

- `Library.java` holds every rule and never prints or reads the keyboard. That is why the tests can use it directly.
- `Main.java` holds the menus.
- Borrowing takes the database lock before it counts copies. A test lets two people race for the last copy and checks that one gets it.
- Tests use a clock they can move forward, so fines are tested without waiting.

The first version was one file of 993 lines that kept everything in memory, so all data was lost when it closed.

## Licence

[MIT](LICENSE).
