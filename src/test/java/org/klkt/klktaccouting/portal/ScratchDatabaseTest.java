package org.klkt.klktaccouting.portal;

import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;
import java.lang.annotation.*;

@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(properties = {
        "database.connections[0].name=businessdb", "database.connections[0].initializePool=true",
        "database.connections[0].url=${TB_TEST_JDBC_URL}", "database.connections[0].username=${TB_TEST_DB_USER}",
        "database.connections[0].password=${TB_TEST_DB_PASSWORD}"})
@EnabledIfEnvironmentVariable(named = "TB_TEST_JDBC_URL", matches = ".+/(trustbook_test|trustbook_agent_test)")
public @interface ScratchDatabaseTest {}
