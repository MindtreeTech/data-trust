package com.datatrust.common;

import com.zaxxer.hikari.HikariDataSource;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Builds the SQL Server pool from {@link DbProperties}; supports SQL login and managed identity. */
@Configuration
public class DataSourceConfig {

    @Bean
    public DataSource dataSource(DbProperties props) {
        HikariDataSource ds = new HikariDataSource();
        ds.setPoolName("datatrust");
        ds.setJdbcUrl(props.jdbcUrl());
        ds.setDriverClassName("com.microsoft.sqlserver.jdbc.SQLServerDriver");
        if (!props.msi()) {
            ds.setUsername(props.user());
            ds.setPassword(props.password());
        }
        ds.setMaximumPoolSize(props.maxPoolSize() == null ? 10 : props.maxPoolSize());
        ds.setMinimumIdle(1);
        ds.setInitializationFailTimeout(-1);
        return ds;
    }
}
