package org.klkt.klktaccouting.core.database;

import java.sql.SQLException;
import org.postgresql.util.PSQLException;

public final class PostgresErrors {
    private PostgresErrors() {}

    public static String message(SQLException error, String fallback) {
        return error instanceof PSQLException pg && pg.getServerErrorMessage() != null
                ? pg.getServerErrorMessage().getMessage() : fallback;
    }
}
