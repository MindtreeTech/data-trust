package com.datatrust.common.person;

import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Read access to people (dt.person) and domain ownership, shared by all modules. */
@Service
public class PersonService {

    private static final RowMapper<Person> MAPPER = (rs, i) -> new Person(rs.getString("id"),
            rs.getString("display_name"), rs.getString("email"), rs.getString("team"), rs.getString("entra_oid"));

    private final JdbcClient jdbc;

    public PersonService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Person> find(String id) {
        if (id == null) {
            return Optional.empty();
        }
        return jdbc.sql("SELECT id, display_name, email, team, entra_oid FROM dt.person WHERE id = :id")
                .param("id", id).query(MAPPER).optional();
    }

    /** People whose name, team or email contains {@code q} (all when blank), at most 50. */
    public List<Person> search(String q) {
        String where = q == null || q.isBlank() ? "" : " WHERE display_name LIKE :like OR team LIKE :like OR email LIKE :like";
        var spec = jdbc.sql("SELECT TOP 50 id, display_name, email, team, entra_oid FROM dt.person" + where + " ORDER BY display_name");
        if (!where.isEmpty()) {
            spec = spec.param("like", "%" + q.trim().replace("[", "[[]").replace("%", "[%]").replace("_", "[_]") + "%");
        }
        return spec.query(MAPPER).list();
    }

    public Optional<Person> findByEntraOid(String oid) {
        return jdbc.sql("SELECT id, display_name, email, team, entra_oid FROM dt.person WHERE entra_oid = :oid")
                .param("oid", oid).query(MAPPER).optional();
    }

    public String displayName(String id) {
        return find(id).map(Person::displayName).orElse(id);
    }

    /** Domain codes this person owns (dt.domain.owner_person_id). */
    public List<String> ownedDomains(String personId) {
        return jdbc.sql("SELECT code FROM dt.domain WHERE owner_person_id = :id ORDER BY code")
                .param("id", personId).query(String.class).list();
    }

    public Optional<String> domainOwner(String domainCode) {
        return jdbc.sql("SELECT owner_person_id FROM dt.domain WHERE code = :code")
                .param("code", domainCode).query(String.class).optional();
    }
}
