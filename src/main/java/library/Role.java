package library;

/** Who a person is, and how long they may keep a book. */
public enum Role {
    ADMIN(0), STUDENT(10), TEACHER(60);

    public final int loanDays;

    Role(int loanDays) {
        this.loanDays = loanDays;
    }
}
