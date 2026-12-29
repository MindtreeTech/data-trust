package com.datatrust.security;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Dataset visibility (contract section 4): domain in the caller's {@code domains} claim (or {@code *});
 * {@code RESTRICTED} datasets only for the dataset or domain owner, stewards and admins.
 * Provides the same rule as SQL (for list queries) and in Java (for single datasets).
 */
public final class Visibility {

    private Visibility() {
    }

    /** SQL predicate over a {@code dt.dataset_profile} alias; bind {@link #params(CurrentUser)}. */
    public static String predicate(String alias) {
        String a = alias;
        return "((:vAll = 1 OR " + a + ".domain_code IN (:vDomains)) AND (" + a + ".classification <> 'RESTRICTED'"
                + " OR :vPriv = 1 OR " + a + ".owner_person_id = :vUid"
                + " OR EXISTS (SELECT 1 FROM dt.domain vd WHERE vd.code = " + a + ".domain_code AND vd.owner_person_id = :vUid)))";
    }

    public static Map<String, Object> params(CurrentUser user) {
        Map<String, Object> p = new HashMap<>();
        p.put("vAll", user.allDomains() ? 1 : 0);
        List<String> domains = user.domains().isEmpty() ? List.of("-") : List.copyOf(user.domains());
        p.put("vDomains", domains);
        p.put("vPriv", user.privileged() ? 1 : 0);
        p.put("vUid", user.id());
        return p;
    }

    public static boolean canSee(CurrentUser user, String domainCode, String classification, String ownerId,
            String domainOwnerId) {
        if (!user.canSeeDomain(domainCode)) {
            return false;
        }
        if (!"RESTRICTED".equals(classification)) {
            return true;
        }
        return user.privileged() || user.id().equals(ownerId) || user.id().equals(domainOwnerId);
    }
}
