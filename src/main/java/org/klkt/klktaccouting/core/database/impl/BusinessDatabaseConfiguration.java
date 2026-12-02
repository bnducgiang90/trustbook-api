package org.klkt.klktaccouting.core.database.impl;

import com.zaxxer.hikari.HikariDataSource;
import org.klkt.klktaccouting.core.database.rdbms.DatabaseConfig;
import org.klkt.klktaccouting.core.database.rdbms.DataSourceFactory;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.TransactionAwareDataSourceProxy;

@Configuration(proxyBeanMethods = false)
public class BusinessDatabaseConfiguration {
    @Bean(destroyMethod = "close")
    public HikariDataSource businessDataSource(DatabaseConfig config) {
        var business = config.getConnections().stream()
                .filter(db -> "businessdb".equals(db.getName()) && db.isInitializePool())
                .toList();
        if (business.size() != 1) {
            throw new IllegalStateException("Configure exactly one enabled businessdb connection");
        }
        return DataSourceFactory.createDataSource(business.get(0));
    }

    @Bean
    public IDatabaseExecutor businessDbExecutor(HikariDataSource businessDataSource) {
        // Existing JDBC methods use try-with-resources. The proxy releases the
        // physical connection only when the enclosing Spring transaction ends.
        var jdbc = new TransactionAwareDataSourceProxy(businessDataSource);
        String url = businessDataSource.getJdbcUrl();
        if (url.startsWith("jdbc:postgresql:")) return new PostgresExecutor(jdbc);
        if (url.startsWith("jdbc:mysql:")) return new MysqlExecutor(jdbc);
        if (url.startsWith("jdbc:oracle:")) return new OracleExecutor(jdbc);
        throw new IllegalStateException("Unsupported JDBC driver for businessdb");
    }
}
