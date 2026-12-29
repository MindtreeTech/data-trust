package com.datatrust.common;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Database connection settings (contract sections 3 and 9). {@code auth=sql} uses user/password,
 * {@code auth=msi} uses the managed identity ({@code authentication=ActiveDirectoryManagedIdentity}).
 * {@code url}, when set, is used as is (tests).
 */
@ConfigurationProperties("dt.db")
public record DbProperties(String url, String host, Integer port, String name, String user, String password,
        String auth, String azureClientId, Boolean encrypt, Boolean trustServerCertificate, Integer maxPoolSize) {

    public boolean msi() {
        return "msi".equalsIgnoreCase(auth);
    }

    public String jdbcUrl() {
        if (url != null && !url.isBlank()) {
            return url;
        }
        StringBuilder sb = new StringBuilder("jdbc:sqlserver://")
                .append(host == null || host.isBlank() ? "localhost" : host)
                .append(':').append(port == null ? 1433 : port)
                .append(";databaseName=").append(name == null || name.isBlank() ? "DataTrust" : name)
                .append(";encrypt=").append(encrypt == null || encrypt)
                .append(";trustServerCertificate=").append(trustServerCertificate == null || trustServerCertificate)
                .append(";applicationName=datatrust-backend");
        if (msi()) {
            sb.append(";authentication=ActiveDirectoryManagedIdentity");
            if (azureClientId != null && !azureClientId.isBlank()) {
                sb.append(";msiClientId=").append(azureClientId);
            }
        }
        return sb.toString();
    }
}
