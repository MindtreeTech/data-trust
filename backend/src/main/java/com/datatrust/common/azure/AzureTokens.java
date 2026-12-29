package com.datatrust.common.azure;

import com.azure.core.credential.TokenRequestContext;
import com.azure.identity.DefaultAzureCredential;
import com.azure.identity.DefaultAzureCredentialBuilder;
import org.springframework.stereotype.Component;

/**
 * Access tokens for Azure services (Purview, AI Search, Event Grid) from the managed identity via
 * {@link DefaultAzureCredential}. The credential is created lazily so local mode never touches Azure.
 */
@Component
public class AzureTokens {

    private volatile DefaultAzureCredential credential;

    public String token(String scope) {
        var token = credential().getTokenSync(new TokenRequestContext().addScopes(scope));
        return token.getToken();
    }

    private DefaultAzureCredential credential() {
        DefaultAzureCredential c = credential;
        if (c == null) {
            synchronized (this) {
                c = credential;
                if (c == null) {
                    String clientId = System.getenv("AZURE_CLIENT_ID");
                    DefaultAzureCredentialBuilder b = new DefaultAzureCredentialBuilder();
                    if (clientId != null && !clientId.isBlank()) {
                        b.managedIdentityClientId(clientId);
                    }
                    c = b.build();
                    credential = c;
                }
            }
        }
        return c;
    }
}
