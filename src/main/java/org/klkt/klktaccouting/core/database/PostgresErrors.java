package org.klkt.klktaccouting.core.database;

import java.sql.SQLException;
import org.postgresql.util.PSQLException;

public final class PostgresErrors {
    private PostgresErrors() {}

    /** JSON detail the database attached to a business error, or null. */
    public static String detail(SQLException error) {
        return error instanceof PSQLException pg && pg.getServerErrorMessage() != null
                ? pg.getServerErrorMessage().getDetail() : null;
    }

    public static String message(SQLException error, String fallback) {
        return error instanceof PSQLException pg && pg.getServerErrorMessage() != null
                ? pg.getServerErrorMessage().getMessage() : fallback;
    }

    /** Name of the constraint or unique index the statement broke, or an empty string. */
    public static String constraint(SQLException error) {
        return error instanceof PSQLException pg && pg.getServerErrorMessage() != null
                && pg.getServerErrorMessage().getConstraint() != null ? pg.getServerErrorMessage().getConstraint() : "";
    }
}
