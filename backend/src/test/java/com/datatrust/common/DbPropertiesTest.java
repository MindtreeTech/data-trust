package com.datatrust.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class DbPropertiesTest {

    @Test
    void sqlAuthUrl() {
        var p = new DbProperties(null, "sqlserver", 1433, "DataTrust", "dt_app", "pw", "sql", null, true, true, null);
        assertThat(p.jdbcUrl()).startsWith("jdbc:sqlserver://sqlserver:1433;databaseName=DataTrust;encrypt=true")
                .doesNotContain("authentication");
        assertThat(p.msi()).isFalse();
    }

    @Test
    void managedIdentityUrl() {
        var p = new DbProperties("", "dt-sql.database.windows.net", 1433, "DataTrust", null, null, "msi", "client-1",
                true, false, null);
        assertThat(p.jdbcUrl()).contains(";authentication=ActiveDirectoryManagedIdentity;msiClientId=client-1")
                .contains("trustServerCertificate=false");
        assertThat(p.msi()).isTrue();
    }

    @Test
    void explicitUrlWins() {
        var p = new DbProperties("jdbc:sqlserver://x;databaseName=y", "h", 1, "n", "u", "p", "sql", null, null, null, null);
        assertThat(p.jdbcUrl()).isEqualTo("jdbc:sqlserver://x;databaseName=y");
    }
}
